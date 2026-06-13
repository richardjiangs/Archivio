(() => {
    const $ = (selector, root = document) => root.querySelector(selector);
    const $$ = (selector, root = document) => Array.from(root.querySelectorAll(selector));

    const state = {
        roots: [],
        recent: [],
        bookmarks: [],
        activePane: "left",
        panes: {
            left: { path: "", parent: null, items: [], selected: new Set(), loading: false, label: "" },
        },
        selectionMode: false,
        clipboard: null,
        sort: "name",
        developer: false,
        theme: localStorage.getItem("archivio.theme") || "light",
        account: null,
        preview: null,
        previewMode: "preview",
        thumbnailCache: new Map(),
        renderToken: 0,
    };

    const refs = {
        androidBanner: $("#androidBanner"),
        androidCountdown: $("#androidCountdown"),
        closeAndroidBannerButton: $("#closeAndroidBannerButton"),
        copyAndroidUrlButton: $("#copyAndroidUrlButton"),
        rootsList: $("#rootsList"),
        recentList: $("#recentList"),
        showRecentButton: $("#showRecentButton"),
        bookmarkList: $("#bookmarkList"),
        permissionPanel: $("#permissionPanel"),
        permissionButton: $("#permissionButton"),
        storageMeter: $("#storageMeter"),
        storageText: $("#storageText"),
        pathInput: $("#pathInput"),
        upButton: $("#upButton"),
        refreshButton: $("#refreshButton"),
        homeButton: $("#homeButton"),
        accountButton: $("#accountButton"),
        themeButton: $("#themeButton"),
        developerButton: $("#developerButton"),
        selectModeButton: $("#selectModeButton"),
        searchInput: $("#searchInput"),
        searchButton: $("#searchButton"),
        sortSelect: $("#sortSelect"),
        selectionBar: $("#selectionBar"),
        selectionText: $("#selectionText"),
        developerPanel: $("#developerPanel"),
        developerOutput: $("#developerOutput"),
        previewModal: $("#previewModal"),
        previewTitle: $("#previewTitle"),
        previewMeta: $("#previewMeta"),
        previewBody: $("#previewBody"),
        closePreviewButton: $("#closePreviewButton"),
        previewModeButton: $("#previewModeButton"),
        editModeButton: $("#editModeButton"),
        savePreviewButton: $("#savePreviewButton"),
        openExternalButton: $("#openExternalButton"),
        shareButton: $("#shareButton"),
        hashButton: $("#hashButton"),
        accountModal: $("#accountModal"),
        closeAccountButton: $("#closeAccountButton"),
        loginForm: $("#loginForm"),
        signupForm: $("#signupForm"),
        logoutButton: $("#logoutButton"),
        accountStatus: $("#accountStatus"),
        toast: $("#toast"),
    };

    function nativeCall(objectName, method, ...args) {
        const bridge = window[objectName];
        if (!bridge || typeof bridge[method] !== "function") {
            return { ok: false, error: "Native bridge unavailable." };
        }
        try {
            return JSON.parse(bridge[method](...args));
        } catch (error) {
            return { ok: false, error: error.message || String(error) };
        }
    }

    function files(method, ...args) {
        const result = nativeCall("ArchivioFiles", method, ...args);
        if (!result.ok) throw new Error(result.error || "File operation failed.");
        return result.data;
    }

    function account(method, ...args) {
        const result = nativeCall("ArchivioAccount", method, ...args);
        if (!result.ok) throw new Error(result.error || "Account operation failed.");
        return result.data;
    }

    function toast(message) {
        refs.toast.textContent = message;
        refs.toast.classList.add("is-visible");
        clearTimeout(toast.timer);
        toast.timer = setTimeout(() => refs.toast.classList.remove("is-visible"), 2600);
    }

    function setChildren(parent, children) {
        parent.textContent = "";
        children.forEach((child) => parent.appendChild(child));
    }

    function humanBytes(bytes) {
        if (bytes === null || bytes === undefined) return "";
        const units = ["B", "KB", "MB", "GB", "TB"];
        let value = Number(bytes);
        let unit = 0;
        while (value >= 1024 && unit < units.length - 1) {
            value /= 1024;
            unit += 1;
        }
        return `${value >= 10 || unit === 0 ? value.toFixed(0) : value.toFixed(1)} ${units[unit]}`;
    }

    function humanDate(time) {
        if (!time) return "";
        return new Intl.DateTimeFormat(undefined, {
            year: "numeric",
            month: "short",
            day: "2-digit",
            hour: "2-digit",
            minute: "2-digit",
        }).format(new Date(time));
    }

    function dirname(path) {
        const trimmed = path.replace(/\/+$/, "");
        const index = trimmed.lastIndexOf("/");
        return index <= 0 ? "/" : trimmed.slice(0, index);
    }

    function basename(path) {
        return path.split("/").filter(Boolean).pop() || path;
    }

    function joinPath(parent, name) {
        return parent.endsWith("/") ? parent + name : `${parent}/${name}`;
    }

    function currentPane() {
        return state.panes[state.activePane] || state.panes.left;
    }

    function currentSelection() {
        return Array.from(currentPane().selected);
    }

    function selectedItems() {
        const pane = currentPane();
        return currentSelection().map((path) =>
            pane.items.find((item) => item.path === path) || { path, name: basename(path) }
        );
    }

    function setActivePane(name) {
        state.activePane = "left";
        $$(".pane").forEach((pane) => pane.classList.toggle("is-active", pane.dataset.pane === "left"));
        refs.pathInput.value = currentPane().path || "";
        updateSelectionBar();
        updateStorage();
        updateDeveloper();
    }

    function setSelectionMode(enabled) {
        state.selectionMode = enabled;
        document.body.classList.toggle("select-mode", enabled);
        refs.selectModeButton.classList.toggle("is-active", enabled);
        if (!enabled) {
            state.panes.left.selected.clear();
        }
        renderPane("left");
        updateSelectionBar();
    }

    function itemIcon(item) {
        if (item.directory) return { text: "", cls: "folder" };
        const ext = item.extension || "";
        if (["png", "jpg", "jpeg", "gif", "webp", "heic", "svg"].includes(ext)) return { text: "I", cls: "image" };
        if (["zip", "apk", "jar", "tar", "gz", "7z", "rar", "docx", "pptx"].includes(ext)) return { text: ext.slice(0, 1).toUpperCase(), cls: "archive" };
        if (["html", "htm", "css", "js", "go", "cpp", "c", "h", "hpp", "tex", "latex", "md", "txt", "json", "xml", "stl", "step", "stp"].includes(ext)) {
            return { text: ext || "TXT", cls: "text" };
        }
        return { text: "D", cls: "" };
    }

    function itemSubtitle(item, pane) {
        if (item.directory) return "Folder";
        if (pane.label && pane.label.startsWith("Recent")) return dirname(item.path);
        if (pane.label && pane.label.startsWith("Search")) return dirname(item.path);
        return `${humanBytes(item.size)} - ${humanDate(item.modified)}`;
    }

    function sortItems(items) {
        const copy = items.slice();
        copy.sort((a, b) => {
            if (a.directory !== b.directory) return a.directory ? -1 : 1;
            if (state.sort === "size") return Number(b.size || 0) - Number(a.size || 0) || a.name.localeCompare(b.name);
            if (state.sort === "modified") return Number(b.modified || 0) - Number(a.modified || 0) || a.name.localeCompare(b.name);
            if (state.sort === "type") return (a.extension || "").localeCompare(b.extension || "") || a.name.localeCompare(b.name);
            return a.name.localeCompare(b.name, undefined, { sensitivity: "base" });
        });
        return copy;
    }

    function renderRoots() {
        setChildren(refs.rootsList, state.roots.map((root) => {
            const button = document.createElement("button");
            button.className = "location-chip";
            button.type = "button";
            button.textContent = root.label;
            button.title = root.path;
            button.addEventListener("click", () => loadPane(state.activePane, root.path));
            return button;
        }));

        setChildren(refs.recentList, state.recent.length ? state.recent.map((item) => {
            const button = document.createElement("button");
            button.className = "nav-item";
            button.type = "button";
            button.innerHTML = "<span>R</span><span></span>";
            button.lastElementChild.textContent = item.name;
            button.title = item.path;
            button.addEventListener("click", () => openPreview(item));
            return button;
        }) : [emptyNavItem("No recent files yet")]);

        setChildren(refs.bookmarkList, state.bookmarks.length ? state.bookmarks.map((path) => {
            const button = document.createElement("button");
            button.className = "nav-item";
            button.type = "button";
            button.innerHTML = "<span>*</span><span></span>";
            button.lastElementChild.textContent = basename(path);
            button.title = path;
            button.addEventListener("click", () => loadPane(state.activePane, path));
            return button;
        }) : [emptyNavItem("No bookmarks yet")]);
    }

    function emptyNavItem(text) {
        const item = document.createElement("div");
        item.className = "muted-line";
        item.textContent = text;
        return item;
    }

    function renderPane(name) {
        const pane = state.panes[name];
        const list = $(`#${name}List`);
        const crumb = $(`#${name}Crumb`);
        if (!pane || !list || !crumb) return;
        state.renderToken += 1;
        const renderToken = state.renderToken;
        crumb.textContent = pane.label || pane.path || "Not loaded";

        if (pane.loading) {
            list.innerHTML = "<div class=\"empty-state panel-section\">Loading...</div>";
            return;
        }
        if (!pane.items.length) {
            const message = pane.label
                ? "No files"
                : "No files shown. If this folder should contain files, open Access and grant All files access.";
            list.innerHTML = `<div class="empty-state panel-section">${message}</div>`;
            return;
        }

        const rows = sortItems(pane.items).map((item) => {
            const row = document.createElement("div");
            row.className = `file-row${pane.selected.has(item.path) ? " is-selected" : ""}`;
            row.dataset.path = item.path;

            const checkbox = document.createElement("input");
            checkbox.className = "file-check";
            checkbox.type = "checkbox";
            checkbox.checked = pane.selected.has(item.path);
            checkbox.setAttribute("aria-label", `Select ${item.name}`);
            checkbox.addEventListener("click", (event) => {
                event.stopPropagation();
                toggleSelection(name, item.path);
            });

            const openButton = document.createElement("button");
            openButton.className = "file-name";
            openButton.type = "button";
            openButton.title = item.path;

            const icon = createFileIcon(item);
            const fileText = document.createElement("span");
            fileText.className = "file-text";
            const title = document.createElement("span");
            title.className = "file-title";
            title.textContent = item.name || basename(item.path);
            const subtitle = document.createElement("span");
            subtitle.className = "file-subtitle";
            subtitle.textContent = itemSubtitle(item, pane);
            fileText.append(title, subtitle);
            openButton.append(icon, fileText);

            const meta = document.createElement("span");
            meta.className = "file-meta";
            meta.textContent = item.directory ? "" : humanBytes(item.size);

            let longPressTimer = null;
            row.addEventListener("pointerdown", () => {
                longPressTimer = setTimeout(() => {
                    setActivePane(name);
                    setSelectionMode(true);
                    toggleSelection(name, item.path);
                }, 520);
            });
            row.addEventListener("pointerup", () => clearTimeout(longPressTimer));
            row.addEventListener("pointerleave", () => clearTimeout(longPressTimer));
            row.addEventListener("contextmenu", (event) => {
                event.preventDefault();
                setActivePane(name);
                setSelectionMode(true);
                toggleSelection(name, item.path);
            });
            row.addEventListener("click", () => {
                setActivePane(name);
                if (state.selectionMode) {
                    toggleSelection(name, item.path);
                } else if (item.directory) {
                    loadPane(name, item.path);
                } else {
                    openPreview(item);
                }
            });

            row.append(checkbox, openButton, meta);
            return row;
        });
        setChildren(list, rows);
        hydrateThumbnails(renderToken, pane.items);
    }

    function createFileIcon(item) {
        const icon = itemIcon(item);
        const node = document.createElement("span");
        node.className = `file-icon ${item.directory ? "folder" : `preview ${icon.cls}`}`;
        node.setAttribute("aria-hidden", "true");

        if (item.directory) {
            const label = document.createElement("span");
            label.className = "thumb-label";
            label.textContent = icon.text;
            node.appendChild(label);
            return node;
        }

        node.dataset.thumbPath = item.path;
        const card = document.createElement("span");
        card.className = "thumb-card";
        for (let index = 0; index < 7; index += 1) {
            const line = document.createElement("span");
            line.className = `line${index % 3 === 2 ? " short" : ""}`;
            card.appendChild(line);
        }
        const ext = document.createElement("span");
        ext.className = "thumb-ext";
        ext.textContent = (item.extension || icon.text || "file").slice(0, 5);
        node.append(card, ext);
        return node;
    }

    function hydrateThumbnails(renderToken, items) {
        const filesToLoad = items
            .filter((item) => !item.directory)
            .slice(0, 80);
        let index = 0;

        function next() {
            if (renderToken !== state.renderToken || index >= filesToLoad.length) return;
            const item = filesToLoad[index];
            index += 1;
            const icon = document.querySelector(`.file-icon[data-thumb-path="${cssEscape(item.path)}"]`);
            if (icon) renderThumbnail(icon, item);
            setTimeout(next, 12);
        }

        setTimeout(next, 0);
    }

    function cssEscape(value) {
        if (window.CSS?.escape) return CSS.escape(value);
        return String(value).replace(/["\\]/g, "\\$&");
    }

    function renderThumbnail(icon, item) {
        try {
            let thumb = state.thumbnailCache.get(item.path);
            if (!thumb) {
                thumb = files("thumbnailFile", item.path, 8192);
                state.thumbnailCache.set(item.path, thumb);
            }
            icon.textContent = "";
            icon.className = `file-icon preview is-${thumb.kind || "file"}`;
            const ext = document.createElement("span");
            ext.className = "thumb-ext";
            ext.textContent = (item.extension || thumb.kind || "file").slice(0, 5);

            if (thumb.kind === "image" && thumb.dataUrl) {
                const image = document.createElement("img");
                image.alt = "";
                image.src = thumb.dataUrl;
                icon.append(image, ext);
                return;
            }

            if (thumb.kind === "html") {
                const frame = document.createElement("iframe");
                frame.setAttribute("sandbox", "");
                frame.srcdoc = thumb.text || "";
                icon.append(frame, ext);
                return;
            }

            const card = document.createElement("span");
            card.className = "thumb-card";
            const words = String(thumb.text || item.name || "")
                .replace(/\s+/g, " ")
                .trim()
                .slice(0, 120);
            if (words) {
                words.split(" ").slice(0, 10).forEach((word, wordIndex) => {
                    const line = document.createElement("span");
                    line.className = `line${word.length < 5 || wordIndex % 3 === 2 ? " short" : ""}`;
                    line.style.width = `${Math.min(92, Math.max(36, word.length * 8))}%`;
                    card.appendChild(line);
                });
            } else {
                for (let index = 0; index < 6; index += 1) {
                    const line = document.createElement("span");
                    line.className = `line${index % 3 === 2 ? " short" : ""}`;
                    card.appendChild(line);
                }
            }
            icon.append(card, ext);
        } catch {
            const fallback = itemIcon(item);
            icon.textContent = fallback.text;
            icon.className = `file-icon ${fallback.cls}`;
        }
    }

    function toggleSelection(paneName, path) {
        const selected = state.panes[paneName].selected;
        if (selected.has(path)) selected.delete(path);
        else selected.add(path);
        renderPane(paneName);
        updateSelectionBar();
    }

    function updateSelectionBar() {
        const count = currentPane().selected.size;
        refs.selectionText.textContent = `${count} selected`;
        refs.selectionBar.hidden = !state.selectionMode && count === 0;
    }

    function loadPane(name, path) {
        const paneName = state.panes[name] ? name : "left";
        const pane = state.panes[paneName];
        setActivePane(paneName);
        pane.loading = true;
        pane.label = "";
        pane.selected.clear();
        renderPane(paneName);
        try {
            const data = files("list", path);
            pane.path = data.path;
            pane.parent = data.parent || null;
            pane.items = data.items || [];
            refs.pathInput.value = data.path;
            rememberBookmark(data.path);
        } catch (error) {
            toast(error.message);
        } finally {
            pane.loading = false;
            renderPane(paneName);
            updateSelectionBar();
            updateStorage();
        }
    }

    function loadVirtualPane(label, items) {
        const pane = currentPane();
        pane.label = label;
        pane.parent = pane.path || state.roots[0]?.path || "/";
        pane.items = items.slice();
        pane.selected.clear();
        renderPane(state.activePane);
        updateSelectionBar();
    }

    function rememberBookmark(path) {
        if (!path || state.roots.some((root) => root.path === path)) return;
        state.bookmarks = [path, ...state.bookmarks.filter((item) => item !== path)].slice(0, 8);
        localStorage.setItem("archivio.bookmarks", JSON.stringify(state.bookmarks));
        renderRoots();
    }

    function rememberRecent(item) {
        if (!item || item.directory) return;
        state.recent = [item, ...state.recent.filter((existing) => existing.path !== item.path)].slice(0, 50);
        renderRoots();
    }

    function escapeHtml(value) {
        return String(value ?? "")
            .replace(/&/g, "&amp;")
            .replace(/</g, "&lt;")
            .replace(/>/g, "&gt;")
            .replace(/"/g, "&quot;");
    }

    function escapeForElement(value, elementName) {
        return String(value ?? "").replace(new RegExp(`</${elementName}`, "gi"), `<\\/${elementName}`);
    }

    function jsonForScript(value) {
        return JSON.stringify(String(value ?? "")).replace(/<\/script/gi, "<\\/script");
    }

    function inlineMarkdown(value) {
        return escapeHtml(value)
            .replace(/`([^`]+)`/g, "<code>$1</code>")
            .replace(/\*\*([^*]+)\*\*/g, "<strong>$1</strong>")
            .replace(/\*([^*]+)\*/g, "<em>$1</em>");
    }

    function markdownToHtml(markdown) {
        const lines = String(markdown ?? "").replace(/\r\n/g, "\n").split("\n");
        const output = [];
        let inCode = false;
        let inList = false;

        for (const line of lines) {
            if (line.trim().startsWith("```")) {
                if (inList) {
                    output.push("</ul>");
                    inList = false;
                }
                output.push(inCode ? "</code></pre>" : "<pre><code>");
                inCode = !inCode;
                continue;
            }
            if (inCode) {
                output.push(`${escapeHtml(line)}\n`);
                continue;
            }
            const heading = line.match(/^(#{1,6})\s+(.+)$/);
            const list = line.match(/^\s*[-*]\s+(.+)$/);
            if (heading) {
                if (inList) {
                    output.push("</ul>");
                    inList = false;
                }
                const level = heading[1].length;
                output.push(`<h${level}>${inlineMarkdown(heading[2])}</h${level}>`);
            } else if (list) {
                if (!inList) {
                    output.push("<ul>");
                    inList = true;
                }
                output.push(`<li>${inlineMarkdown(list[1])}</li>`);
            } else if (line.trim()) {
                if (inList) {
                    output.push("</ul>");
                    inList = false;
                }
                output.push(`<p>${inlineMarkdown(line)}</p>`);
            } else if (inList) {
                output.push("</ul>");
                inList = false;
            }
        }
        if (inCode) output.push("</code></pre>");
        if (inList) output.push("</ul>");
        return output.join("\n");
    }

    function previewShell(title, body, extraHead = "") {
        return `<!doctype html>
<html>
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${escapeHtml(title)}</title>
<style>
body{margin:0;padding:20px;font:15px/1.55 system-ui,-apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif;color:#172024;background:#fff}
pre{white-space:pre-wrap;overflow-wrap:anywhere;padding:14px;border:1px solid #d8e1e4;border-radius:8px;background:#f4f7f8}
code{font-family:"Roboto Mono","SFMono-Regular",Consolas,monospace}
img,video,audio{max-width:100%;height:auto}
#console{margin-top:16px}
</style>
${extraHead}
</head>
<body>${body}</body>
</html>`;
    }

    function previewSrcdoc(preview) {
        const file = preview.file || {};
        const ext = (file.extension || "").toLowerCase();
        const text = preview.text || "";

        if (ext === "html" || ext === "htm" || preview.mime === "text/html") {
            return text;
        }
        if (ext === "md" || ext === "markdown") {
            return previewShell(file.name, markdownToHtml(text));
        }
        if (ext === "css") {
            return previewShell(
                file.name,
                `<main class="css-sample"><h1>CSS Preview</h1><p>This page is styled by ${escapeHtml(file.name)}.</p><button>Sample button</button><pre><code>${escapeHtml(text)}</code></pre></main>`,
                `<style>${escapeForElement(text, "style")}</style>`,
            );
        }
        if (ext === "js") {
            return previewShell(
                file.name,
                `<h1>JavaScript Preview</h1><p>Console output appears below.</p><pre id="console"></pre><script>
const source=${jsonForScript(text)};
const box=document.getElementById("console");
window.onerror=(message,sourceUrl,line,column,error)=>{ console.error(error && error.stack ? error.stack : message); return true; };
window.onunhandledrejection=(event)=>{ console.error(event.reason && event.reason.stack ? event.reason.stack : event.reason); event.preventDefault(); };
for (const name of ["log","info","warn","error"]) {
  const original=console[name].bind(console);
  console[name]=(...args)=>{ original(...args); box.textContent += args.map(String).join(" ") + "\\n"; };
}
try { (0, eval)(source); } catch (error) { console.error(error && error.stack ? error.stack : error); }
<\/script>`,
            );
        }
        if (preview.kind === "document") {
            return previewShell(file.name, `<h1>${escapeHtml(file.name)}</h1><pre>${escapeHtml(text)}</pre>`);
        }
        if (preview.kind === "model") {
            return previewShell(file.name, `<h1>Model Preview</h1><pre>${escapeHtml(text)}</pre>`);
        }
        return previewShell(file.name, `<pre><code>${escapeHtml(text || preview.dataUrl || "No preview data.")}</code></pre>`);
    }

    function renderPreview() {
        const preview = state.preview;
        if (!preview) return;
        refs.previewBody.textContent = "";
        refs.previewModeButton.classList.toggle("is-active", state.previewMode === "preview");
        refs.editModeButton.classList.toggle("is-active", state.previewMode === "edit");
        refs.editModeButton.disabled = !preview.editable;
        refs.savePreviewButton.hidden = !(preview.editable && state.previewMode === "edit");

        if (state.previewMode === "edit") {
            const editor = document.createElement("textarea");
            editor.className = "preview-text";
            editor.spellcheck = false;
            editor.readOnly = !preview.editable;
            editor.value = preview.text || "";
            refs.previewBody.appendChild(editor);
            return;
        }

        if (preview.kind === "image") {
            const image = document.createElement("img");
            image.className = "preview-image";
            image.alt = preview.file.name;
            image.src = preview.dataUrl;
            refs.previewBody.appendChild(image);
            return;
        }

        const frame = document.createElement("iframe");
        frame.className = "preview-frame";
        frame.title = `${preview.file.name} preview`;
        frame.setAttribute("sandbox", "allow-scripts allow-forms allow-modals");
        frame.srcdoc = previewSrcdoc(preview);
        refs.previewBody.appendChild(frame);
    }

    function openPreview(itemOrPath) {
        const path = typeof itemOrPath === "string" ? itemOrPath : itemOrPath.path;
        try {
            const preview = files("previewFile", path, 1024 * 1024 * 2);
            state.preview = preview;
            const ext = (preview.file.extension || "").toLowerCase();
            const renderedText = ["html", "htm", "md", "markdown", "css", "js", "svg"].includes(ext);
            state.previewMode = preview.kind === "text" && !renderedText ? "edit" : "preview";
            rememberRecent(preview.file);
            refs.previewTitle.textContent = preview.file.name;
            refs.previewMeta.textContent = `${preview.file.path} - ${humanBytes(preview.file.size)} - ${preview.kind}`;
            renderPreview();
            refs.previewModal.hidden = false;
        } catch (error) {
            toast(error.message);
        }
    }

    function closePreview() {
        refs.previewModal.hidden = true;
        state.preview = null;
        state.previewMode = "preview";
        refs.previewBody.textContent = "";
    }

    function requireSelection(selection, exact = null) {
        if (!selection.length) throw new Error("Select at least one item. Tap Select first, then choose files.");
        if (exact !== null && selection.length !== exact) throw new Error(`Select exactly ${exact} item.`);
    }

    function command(name) {
        try {
            const pane = currentPane();
            const selection = currentSelection();
            if (name === "new-folder") {
                const folderName = prompt("Folder name");
                if (folderName) {
                    files("mkdir", pane.path, folderName);
                    loadPane(state.activePane, pane.path);
                }
            }
            if (name === "new-file") {
                const fileName = prompt("File name", "new.txt");
                if (fileName) {
                    files("createFile", pane.path, fileName, "");
                    loadPane(state.activePane, pane.path);
                }
            }
            if (name === "make-site") {
                requireSelection(selection, 1);
                const result = files("createWebsiteFromFile", selection[0]);
                toast(`Created ${result.url}`);
                loadPane(state.activePane, result.folderPath);
                setSelectionMode(false);
            }
            if (name === "rename") {
                requireSelection(selection, 1);
                const oldName = basename(selection[0]);
                const nextName = prompt("New name", oldName);
                if (nextName && nextName !== oldName) {
                    files("rename", selection[0], nextName);
                    loadPane(state.activePane, pane.path);
                    setSelectionMode(false);
                }
            }
            if (name === "delete") {
                requireSelection(selection);
                if (confirm(`Delete ${selection.length} item(s)?`)) {
                    files("delete", JSON.stringify(selection));
                    loadPane(state.activePane, pane.path);
                    setSelectionMode(false);
                }
            }
            if (name === "copy" || name === "move") {
                requireSelection(selection);
                state.clipboard = { mode: name, paths: selection };
                toast(`${name === "copy" ? "Copied" : "Ready to move"} ${selection.length} item(s)`);
            }
            if (name === "paste") {
                if (!state.clipboard) throw new Error("Clipboard is empty.");
                files(state.clipboard.mode, JSON.stringify(state.clipboard.paths), pane.path);
                if (state.clipboard.mode === "move") state.clipboard = null;
                loadPane(state.activePane, pane.path);
                setSelectionMode(false);
            }
            if (name === "zip") {
                requireSelection(selection);
                const zipName = prompt("Archive name", "archive.zip");
                if (zipName) {
                    files("zip", JSON.stringify(selection), joinPath(pane.path, zipName.endsWith(".zip") ? zipName : `${zipName}.zip`));
                    loadPane(state.activePane, pane.path);
                    setSelectionMode(false);
                }
            }
            if (name === "encrypt" || name === "decrypt") {
                requireSelection(selection, 1);
                const password = prompt(name === "encrypt" ? "Encryption password" : "Decryption password");
                if (password) {
                    files(name === "encrypt" ? "encryptFile" : "decryptFile", selection[0], password);
                    loadPane(state.activePane, pane.path);
                    setSelectionMode(false);
                }
            }
        } catch (error) {
            toast(error.message);
        }
    }

    function updateStorage() {
        const path = currentPane().path;
        if (!path) return;
        try {
            const stats = files("storageStats", path);
            const used = Number(stats.usedBytes || 0);
            const total = Number(stats.totalBytes || 1);
            const percent = Math.min(100, Math.max(0, Math.round((used / total) * 100)));
            refs.storageMeter.style.width = `${percent}%`;
            refs.storageText.textContent = `${humanBytes(used)} used of ${humanBytes(total)}`;
        } catch {
            refs.storageText.textContent = "Unavailable";
        }
    }

    function updateDeveloper() {
        refs.developerPanel.hidden = !state.developer;
        if (!state.developer) return;
        let diagnostics = {};
        try {
            diagnostics = files("diagnostics");
        } catch (error) {
            diagnostics = { error: error.message };
        }
        refs.developerOutput.textContent = JSON.stringify({
            activePane: state.activePane,
            path: currentPane().path,
            label: currentPane().label,
            selected: currentSelection(),
            clipboard: state.clipboard,
            preview: state.preview?.file?.path || null,
            account: state.account,
            diagnostics,
        }, null, 2);
    }

    function setTheme(theme) {
        state.theme = theme;
        document.body.classList.toggle("theme-dark", theme === "dark");
        localStorage.setItem("archivio.theme", theme);
    }

    function updateKeepAndroidBanner() {
        if (localStorage.getItem("archivio.hideAndroidBanner") === "1") {
            refs.androidBanner.classList.add("is-collapsed");
            $(".app-shell")?.classList.add("banner-hidden");
            return;
        }
        $(".app-shell")?.classList.remove("banner-hidden");
        refs.androidBanner.classList.remove("is-collapsed");
        const target = new Date("2026-09-01T00:00:00Z").getTime();
        const days = Math.max(0, Math.ceil((target - Date.now()) / 86400000));
        refs.androidCountdown.textContent = `${days} days until Android app lockdown`;
    }

    function initAccount() {
        try {
            state.account = account("status");
            refs.accountButton.title = state.account.signedIn ? `Signed in as ${state.account.username}` : "Account";
            renderAccountStatus();
        } catch (error) {
            refs.accountStatus.textContent = error.message;
        }
    }

    function renderAccountStatus(extra = "") {
        if (!state.account) {
            refs.accountStatus.textContent = extra;
            return;
        }
        const base = state.account.signedIn
            ? `Signed in as ${state.account.username}.`
            : state.account.hasAccount
                ? "Local account exists."
                : "No local account yet.";
        refs.accountStatus.textContent = extra ? `${base} ${extra}` : base;
    }

    function switchAccountTab(name) {
        $$("[data-account-tab]").forEach((tab) => tab.classList.toggle("is-active", tab.dataset.accountTab === name));
        refs.loginForm.hidden = name !== "login";
        refs.signupForm.hidden = name !== "signup";
    }

    function searchCurrentPane() {
        const query = refs.searchInput.value.trim();
        if (!query) return;
        try {
            const pane = currentPane();
            const base = pane.path || state.roots[0]?.path || "/";
            const result = files("search", base, query, 300);
            loadVirtualPane(`Search: ${query}`, result.results || []);
            toast(`${currentPane().items.length} result(s)`);
        } catch (error) {
            toast(error.message);
        }
    }

    function loadRecentFiles() {
        try {
            const rootPath = state.roots[0]?.path;
            if (!rootPath) return;
            const result = files("recentFiles", rootPath, 50);
            state.recent = result.results || [];
            renderRoots();
        } catch {
            state.recent = [];
            renderRoots();
        }
    }

    function bindEvents() {
        refs.upButton.addEventListener("click", () => {
            const pane = currentPane();
            if (pane.label) {
                loadPane(state.activePane, pane.path || state.roots[0]?.path || "/");
            } else if (pane.parent) {
                loadPane(state.activePane, pane.parent);
            }
        });
        refs.refreshButton.addEventListener("click", () => loadPane(state.activePane, currentPane().path));
        refs.homeButton.addEventListener("click", () => state.roots[0] && loadPane(state.activePane, state.roots[0].path));
        refs.pathInput.addEventListener("keydown", (event) => {
            if (event.key === "Enter") loadPane(state.activePane, refs.pathInput.value);
        });
        refs.searchInput.addEventListener("keydown", (event) => {
            if (event.key === "Enter") searchCurrentPane();
            if (event.key === "Escape") {
                refs.searchInput.value = "";
                loadPane(state.activePane, currentPane().path);
            }
        });
        refs.searchButton.addEventListener("click", searchCurrentPane);
        refs.sortSelect.addEventListener("change", () => {
            state.sort = refs.sortSelect.value;
            renderPane("left");
        });
        refs.showRecentButton.addEventListener("click", () => loadVirtualPane("Recent files", state.recent));
        refs.selectModeButton.addEventListener("click", () => setSelectionMode(!state.selectionMode));
        $$("[data-command]").forEach((button) => button.addEventListener("click", () => command(button.dataset.command)));
        refs.themeButton.addEventListener("click", () => setTheme(state.theme === "dark" ? "light" : "dark"));
        refs.developerButton.addEventListener("click", () => {
            state.developer = !state.developer;
            refs.developerButton.classList.toggle("is-active", state.developer);
            updateDeveloper();
        });
        refs.permissionButton.addEventListener("click", () => {
            try {
                files("openAllFilesAccessSettings");
            } catch (error) {
                toast(error.message);
            }
        });
        refs.closeAndroidBannerButton.addEventListener("click", () => {
            localStorage.setItem("archivio.hideAndroidBanner", "1");
            refs.androidBanner.classList.add("is-collapsed");
            $(".app-shell")?.classList.add("banner-hidden");
            requestAnimationFrame(() => {
                renderPane(state.activePane);
                updateStorage();
            });
        });
        refs.copyAndroidUrlButton.addEventListener("click", () => {
            navigator.clipboard?.writeText("https://keepandroidopen.org/");
            toast("keepandroidopen.org copied");
        });
        refs.closePreviewButton.addEventListener("click", closePreview);
        refs.previewModal.addEventListener("click", (event) => {
            if (event.target === refs.previewModal) closePreview();
        });
        refs.previewModeButton.addEventListener("click", () => {
            state.previewMode = "preview";
            renderPreview();
        });
        refs.editModeButton.addEventListener("click", () => {
            if (!state.preview?.editable) {
                toast("This file is preview-only.");
                return;
            }
            state.previewMode = "edit";
            renderPreview();
        });
        refs.savePreviewButton.addEventListener("click", () => {
            if (!state.preview?.editable) return;
            const editor = $(".preview-text", refs.previewBody);
            if (!editor) return;
            try {
                files("writeText", state.preview.file.path, editor.value);
                state.preview.text = editor.value;
                toast("Saved");
                loadPane(state.activePane, currentPane().path);
            } catch (error) {
                toast(error.message);
            }
        });
        refs.openExternalButton.addEventListener("click", () => {
            try {
                if (state.preview) files("openFile", state.preview.file.path);
            } catch (error) {
                toast(error.message);
            }
        });
        refs.shareButton.addEventListener("click", () => {
            try {
                if (state.preview) files("shareFile", state.preview.file.path);
            } catch (error) {
                toast(error.message);
            }
        });
        refs.hashButton.addEventListener("click", () => {
            try {
                if (!state.preview) return;
                const result = files("checksumSha256", state.preview.file.path);
                toast(result.sha256);
            } catch (error) {
                toast(error.message);
            }
        });
        refs.accountButton.addEventListener("click", () => {
            refs.accountModal.hidden = false;
            initAccount();
        });
        refs.closeAccountButton.addEventListener("click", () => refs.accountModal.hidden = true);
        refs.accountModal.addEventListener("click", (event) => {
            if (event.target === refs.accountModal) refs.accountModal.hidden = true;
        });
        $$("[data-account-tab]").forEach((tab) => tab.addEventListener("click", () => switchAccountTab(tab.dataset.accountTab)));
        refs.loginForm.addEventListener("submit", (event) => {
            event.preventDefault();
            const data = new FormData(refs.loginForm);
            try {
                account("login", data.get("identifier") || "", data.get("password") || "", data.get("code") || "");
                initAccount();
                renderAccountStatus("Login complete.");
            } catch (error) {
                renderAccountStatus(error.message);
            }
        });
        refs.signupForm.addEventListener("submit", (event) => {
            event.preventDefault();
            const data = new FormData(refs.signupForm);
            try {
                const result = account(
                    "signUp",
                    data.get("username") || "",
                    data.get("contact") || "",
                    data.get("password") || "",
                    Boolean(data.get("twoFactor")),
                );
                initAccount();
                renderAccountStatus(result.twoFactorSecret ? `2FA secret: ${result.twoFactorSecret}` : "Account created.");
            } catch (error) {
                renderAccountStatus(error.message);
            }
        });
        refs.logoutButton.addEventListener("click", () => {
            try {
                account("logout");
                initAccount();
                renderAccountStatus("Logged out.");
            } catch (error) {
                renderAccountStatus(error.message);
            }
        });
    }

    function init() {
        setTheme(state.theme);
        updateKeepAndroidBanner();
        state.bookmarks = JSON.parse(localStorage.getItem("archivio.bookmarks") || "[]");
        bindEvents();
        initAccount();

        try {
            const data = files("getRoots");
            state.roots = data.roots || [];
            refs.permissionPanel.hidden = Boolean(data.allFilesAccess);
            renderRoots();
            const first = state.roots[0]?.path || "/";
            loadPane("left", first);
            loadRecentFiles();
            setActivePane("left");
        } catch (error) {
            toast(error.message);
        }
    }

    window.ArchivioApp = {
        refresh: () => loadPane(state.activePane, currentPane().path),
        openPath: (path) => loadPane(state.activePane, path),
    };

    init();
})();
