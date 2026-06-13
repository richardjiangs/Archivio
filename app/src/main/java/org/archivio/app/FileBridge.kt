package org.archivio.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.provider.Settings
import android.webkit.JavascriptInterface
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URLConnection
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.Normalizer
import java.util.Base64
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.min

class FileBridge(private val activity: Activity) {
    private val random = SecureRandom()

    @JavascriptInterface
    fun getRoots(): String = wrap {
        val roots = JSONArray()
        val external = Environment.getExternalStorageDirectory()
        roots.put(root("This Device", external, "device"))
        publicDir(Environment.DIRECTORY_DOWNLOADS)?.let { roots.put(root("Downloads", it, "download")) }
        publicDir(Environment.DIRECTORY_DOCUMENTS)?.let { roots.put(root("Documents", it, "document")) }
        publicDir(Environment.DIRECTORY_PICTURES)?.let { roots.put(root("Pictures", it, "image")) }
        publicDir(Environment.DIRECTORY_MUSIC)?.let { roots.put(root("Music", it, "music")) }
        publicDir(Environment.DIRECTORY_MOVIES)?.let { roots.put(root("Videos", it, "video")) }
        activity.getExternalFilesDir(null)?.let { roots.put(root("Archivio sandbox", it, "sandbox")) }
        roots.put(root("Private app files", activity.filesDir, "lock"))

        JSONObject()
            .put("roots", roots)
            .put("allFilesAccess", hasAllFilesAccess())
            .put("packageName", activity.packageName)
            .put("version", "0.1.0")
    }

    @JavascriptInterface
    fun list(path: String): String = wrap {
        val dir = canonicalFile(path)
        require(dir.exists()) { "Path does not exist." }
        require(dir.isDirectory) { "Path is not a folder." }

        val items = JSONArray()
        dir.listFiles()
            ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
            ?.forEach { items.put(fileJson(it)) }

        JSONObject()
            .put("path", dir.absolutePath)
            .put("name", if (dir.parentFile == null) dir.absolutePath else dir.name.ifBlank { dir.absolutePath })
            .put("parent", dir.parentFile?.absolutePath ?: JSONObject.NULL)
            .put("canRead", dir.canRead())
            .put("canWrite", dir.canWrite())
            .put("items", items)
    }

    @JavascriptInterface
    fun mkdir(parentPath: String, name: String): String = wrap {
        val target = childFile(parentPath, name)
        require(!target.exists()) { "A file or folder already exists with that name." }
        require(target.mkdirs()) { "Could not create folder." }
        fileJson(target)
    }

    @JavascriptInterface
    fun createFile(parentPath: String, name: String, contents: String): String = wrap {
        val target = childFile(parentPath, name)
        require(!target.exists()) { "A file or folder already exists with that name." }
        target.parentFile?.mkdirs()
        target.writeText(contents)
        fileJson(target)
    }

    @JavascriptInterface
    fun readText(path: String, maxBytes: Int): String = wrap {
        val file = canonicalFile(path)
        require(file.isFile) { "Only regular files can be opened as text." }
        val limit = maxBytes.coerceIn(1024, 1024 * 1024)
        val bytes = file.inputStream().use { input ->
            val buffer = ByteArray(min(file.length(), limit.toLong()).toInt())
            val count = input.read(buffer)
            if (count <= 0) ByteArray(0) else buffer.copyOf(count)
        }
        JSONObject()
            .put("name", file.name)
            .put("path", file.absolutePath)
            .put("truncated", file.length() > limit)
            .put("text", bytes.toString(Charsets.UTF_8))
    }

    @JavascriptInterface
    fun writeText(path: String, contents: String): String = wrap {
        val file = canonicalFile(path)
        require(file.isFile || !file.exists()) { "Target is not a regular file." }
        file.parentFile?.mkdirs()
        file.writeText(contents)
        fileJson(file)
    }

    @JavascriptInterface
    fun previewFile(path: String, maxBytes: Int): String = wrap {
        val file = canonicalFile(path)
        require(file.isFile) { "Only regular files can be previewed." }
        val ext = file.extension.lowercase(Locale.ROOT)
        val mime = mimeType(file)
        val limit = maxBytes.coerceIn(16 * 1024, 4 * 1024 * 1024)
        val json = JSONObject()
            .put("file", fileJson(file))
            .put("mime", mime)
            .put("editable", false)
            .put("truncated", file.length() > limit)

        when {
            mime.startsWith("image/") -> {
                require(file.length() <= 8L * 1024L * 1024L) { "Image is too large for internal preview." }
                val data = Base64.getEncoder().encodeToString(file.readBytes())
                json.put("kind", "image")
                    .put("dataUrl", "data:$mime;base64,$data")
            }
            ext == "docx" -> {
                json.put("kind", "document")
                    .put("text", extractDocxText(file, limit))
            }
            ext == "pptx" -> {
                json.put("kind", "document")
                    .put("text", extractPptxText(file, limit))
            }
            isModelExtension(ext) -> {
                json.put("kind", "model")
                    .put("text", previewModel(file, limit))
            }
            isEditableTextExtension(ext) || mime.startsWith("text/") -> {
                json.put("kind", "text")
                    .put("editable", true)
                    .put("text", readUtf8BestEffort(file, limit))
            }
            else -> {
                json.put("kind", "binary")
                    .put("text", "Binary file\n${file.name}\n${file.length()} bytes\n\nUse Open outside to view with another app.")
            }
        }
    }

    @JavascriptInterface
    fun thumbnailFile(path: String, maxBytes: Int): String = wrap {
        val file = canonicalFile(path)
        require(file.isFile) { "Only regular files can have thumbnails." }
        val ext = file.extension.lowercase(Locale.ROOT)
        val mime = mimeType(file)
        val limit = maxBytes.coerceIn(512, 64 * 1024)
        val json = JSONObject()
            .put("file", fileJson(file))
            .put("mime", mime)

        when {
            mime.startsWith("image/") && file.length() <= 2L * 1024L * 1024L -> {
                val data = Base64.getEncoder().encodeToString(file.readBytes())
                json.put("kind", "image")
                    .put("dataUrl", "data:$mime;base64,$data")
            }
            ext == "html" || ext == "htm" || mime == "text/html" -> {
                json.put("kind", "html")
                    .put("text", readUtf8BestEffort(file, limit))
            }
            ext == "md" || ext == "markdown" -> {
                json.put("kind", "markdown")
                    .put("text", readUtf8BestEffort(file, limit))
            }
            ext == "docx" -> {
                json.put("kind", "document")
                    .put("text", extractDocxText(file, limit))
            }
            ext == "pptx" -> {
                json.put("kind", "document")
                    .put("text", extractPptxText(file, limit))
            }
            isModelExtension(ext) -> {
                json.put("kind", "model")
                    .put("text", previewModel(file, limit))
            }
            isEditableTextExtension(ext) || mime.startsWith("text/") -> {
                json.put("kind", "text")
                    .put("text", readUtf8BestEffort(file, limit))
            }
            else -> {
                json.put("kind", "file")
                    .put("text", ext.ifBlank { mime.substringAfter('/', "file") }.uppercase(Locale.ROOT))
            }
        }
    }

    @JavascriptInterface
    fun rename(path: String, newName: String): String = wrap {
        val source = canonicalFile(path)
        val cleaned = cleanName(newName)
        require(cleaned.isNotBlank()) { "Name cannot be empty." }
        val target = File(source.parentFile, cleaned).canonicalFile
        require(!target.exists()) { "Target already exists." }
        require(source.renameTo(target)) { "Rename failed." }
        fileJson(target)
    }

    @JavascriptInterface
    fun delete(pathsJson: String): String = wrap {
        val paths = parsePaths(pathsJson)
        var deleted = 0
        paths.forEach { path ->
            val file = canonicalFile(path)
            if (file.exists() && deleteRecursively(file)) deleted += 1
        }
        JSONObject().put("deleted", deleted)
    }

    @JavascriptInterface
    fun copy(pathsJson: String, destinationDir: String): String = wrap {
        val destination = canonicalFile(destinationDir)
        require(destination.isDirectory) { "Destination is not a folder." }
        var copied = 0
        parsePaths(pathsJson).forEach { path ->
            val source = canonicalFile(path)
            require(!source.isDirectory || !isInside(destination, source)) {
                "Destination cannot be inside the source folder."
            }
            copyRecursively(source, uniqueChild(destination, source.name))
            copied += 1
        }
        JSONObject().put("copied", copied)
    }

    @JavascriptInterface
    fun move(pathsJson: String, destinationDir: String): String = wrap {
        val destination = canonicalFile(destinationDir)
        require(destination.isDirectory) { "Destination is not a folder." }
        var moved = 0
        parsePaths(pathsJson).forEach { path ->
            val source = canonicalFile(path)
            if (source.parentFile?.canonicalPath == destination.canonicalPath) return@forEach
            require(!source.isDirectory || !isInside(destination, source)) {
                "Destination cannot be inside the source folder."
            }
            val target = uniqueChild(destination, source.name)
            if (!source.renameTo(target)) {
                copyRecursively(source, target)
                deleteRecursively(source)
            }
            moved += 1
        }
        JSONObject().put("moved", moved)
    }

    @JavascriptInterface
    fun search(rootPath: String, query: String, maxResults: Int): String = wrap {
        val root = canonicalFile(rootPath)
        val needle = query.trim().lowercase(Locale.ROOT)
        require(needle.isNotBlank()) { "Search text cannot be empty." }
        val cap = maxResults.coerceIn(1, 500)
        val results = JSONArray()
        walkLimited(root, cap, results) { file ->
            file.name.lowercase(Locale.ROOT).contains(needle)
        }
        JSONObject().put("results", results)
    }

    @JavascriptInterface
    fun recentFiles(rootPath: String, maxResults: Int): String = wrap {
        val root = canonicalFile(rootPath)
        val cap = maxResults.coerceIn(1, 100)
        val indexed = recentFromMediaStore(root, cap)
        if (indexed.length() > 0) {
            return@wrap JSONObject()
                .put("results", indexed)
                .put("source", "mediastore")
        }

        val scanCap = 500
        val files = ArrayList<File>()
        var scanned = 0

        fun scan(file: File) {
            if (scanned >= scanCap || !file.canRead()) return
            scanned += 1
            if (file.isFile) {
                files.add(file)
                return
            }
            file.listFiles()
                ?.sortedByDescending { it.lastModified() }
                ?.forEach { child -> if (scanned < scanCap) scan(child) }
        }

        scan(root)

        val results = JSONArray()
        files.sortedByDescending { it.lastModified() }
            .take(cap)
            .forEach { results.put(fileJson(it)) }

        JSONObject()
            .put("results", results)
            .put("source", "filesystem")
            .put("scanned", scanned)
    }

    @JavascriptInterface
    fun createWebsiteFromFile(path: String): String = wrap {
        val source = canonicalFile(path)
        require(source.isFile) { "Select one regular file to turn into a website." }

        val parent = source.parentFile ?: Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val folder = uniqueChild(parent, safeSlug(source.nameWithoutExtension.ifBlank { "website" }))
        require(folder.mkdirs()) { "Could not create website folder." }

        val index = File(folder, "index.html")
        val url = "https://${folder.name}.surge.sh"
        File(folder, "CNAME").writeText("${folder.name}.surge.sh\n")
        File(folder, "SURGE_URL.txt").writeText("$url\n")
        val ext = source.extension.lowercase(Locale.ROOT)
        val mime = mimeType(source)

        when {
            ext == "html" || ext == "htm" -> {
                FileInputStream(source).use { input ->
                    FileOutputStream(index).use { output -> input.copyTo(output) }
                }
            }
            mime.startsWith("image/") -> {
                val asset = uniqueChild(folder, source.name)
                copyRecursively(source, asset)
                index.writeText(wrapSite(source.nameWithoutExtension, """<img src="${escapeAttr(asset.name)}" alt="${escapeAttr(source.name)}">"""))
            }
            mime.startsWith("video/") -> {
                val asset = uniqueChild(folder, source.name)
                copyRecursively(source, asset)
                index.writeText(wrapSite(source.nameWithoutExtension, """<video controls src="${escapeAttr(asset.name)}"></video>"""))
            }
            mime.startsWith("audio/") -> {
                val asset = uniqueChild(folder, source.name)
                copyRecursively(source, asset)
                index.writeText(wrapSite(source.nameWithoutExtension, """<audio controls src="${escapeAttr(asset.name)}"></audio>"""))
            }
            isTextExtension(ext) || mime.startsWith("text/") -> {
                val text = source.readText(Charsets.UTF_8)
                val body = if (ext == "md" || ext == "markdown") {
                    "<pre>${escapeHtml(text)}</pre>"
                } else {
                    "<pre><code>${escapeHtml(text)}</code></pre>"
                }
                index.writeText(wrapSite(source.nameWithoutExtension, body))
            }
            else -> {
                val asset = uniqueChild(folder, source.name)
                copyRecursively(source, asset)
                index.writeText(wrapSite(source.nameWithoutExtension, """<p><a href="${escapeAttr(asset.name)}">Download ${escapeHtml(source.name)}</a></p>"""))
            }
        }

        JSONObject()
            .put("folderPath", folder.absolutePath)
            .put("indexPath", index.absolutePath)
            .put("url", url)
            .put("note", "Created a surge.sh-ready folder with index.html and CNAME. Uploading requires Surge credentials/network outside Archivio.")
            .put("folder", fileJson(folder))
            .put("index", fileJson(index))
    }

    @JavascriptInterface
    fun storageStats(path: String): String = wrap {
        val stat = StatFs(canonicalFile(path).absolutePath)
        JSONObject()
            .put("totalBytes", stat.totalBytes)
            .put("freeBytes", stat.availableBytes)
            .put("usedBytes", stat.totalBytes - stat.availableBytes)
    }

    @JavascriptInterface
    fun checksumSha256(path: String): String = wrap {
        val file = canonicalFile(path)
        require(file.isFile) { "Only regular files can be hashed." }
        JSONObject().put("sha256", sha256(file))
    }

    @JavascriptInterface
    fun zip(pathsJson: String, destinationZip: String): String = wrap {
        val sources = parsePaths(pathsJson).map { canonicalFile(it) }
        require(sources.isNotEmpty()) { "No files selected." }
        val target = canonicalFile(destinationZip)
        sources.forEach { source ->
            require(!source.isDirectory || !isInside(target, source)) {
                "Archive destination cannot be inside an archived folder."
            }
        }
        target.parentFile?.mkdirs()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(target))).use { zipOut ->
            sources.forEach { source ->
                addZipEntry(zipOut, source, source.parentFile?.absolutePath ?: source.absolutePath)
            }
        }
        fileJson(target)
    }

    @JavascriptInterface
    fun unzip(zipPath: String, destinationDir: String): String = wrap {
        val zipFile = canonicalFile(zipPath)
        val destination = canonicalFile(destinationDir)
        require(zipFile.isFile) { "Archive does not exist." }
        destination.mkdirs()
        var entries = 0
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { input ->
            var entry: ZipEntry? = input.nextEntry
            while (entry != null) {
                val outFile = safeZipTarget(destination, entry.name)
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { output -> input.copyTo(output) }
                }
                entries += 1
                input.closeEntry()
                entry = input.nextEntry
            }
        }
        JSONObject().put("entries", entries)
    }

    @JavascriptInterface
    fun encryptFile(path: String, password: String): String = wrap {
        require(password.length >= 8) { "Encryption password must be at least 8 characters." }
        val source = canonicalFile(path)
        require(source.isFile) { "Only regular files can be encrypted." }
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val target = uniqueChild(source.parentFile ?: activity.filesDir, source.name + ".arcenc")
        FileOutputStream(target).use { output ->
            output.write("ARCHIVIO1".toByteArray(Charsets.US_ASCII))
            output.write(salt)
            output.write(iv)
            FileInputStream(source).use { input ->
                javax.crypto.CipherOutputStream(output, cipher).use { cipherOut -> input.copyTo(cipherOut) }
            }
        }
        fileJson(target)
    }

    @JavascriptInterface
    fun decryptFile(path: String, password: String): String = wrap {
        val source = canonicalFile(path)
        require(source.isFile) { "Only regular files can be decrypted." }
        lateinit var target: File
        FileInputStream(source).use { input ->
            val header = input.readNBytesCompat(9).toString(Charsets.US_ASCII)
            require(header == "ARCHIVIO1") { "This is not an Archivio encrypted file." }
            val salt = input.readNBytesCompat(16)
            val iv = input.readNBytesCompat(12)
            val key = deriveKey(password, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            val outputName = source.name.removeSuffix(".arcenc").ifBlank { "decrypted" }
            target = uniqueChild(source.parentFile ?: activity.filesDir, outputName)
            FileOutputStream(target).use { output ->
                javax.crypto.CipherInputStream(input, cipher).use { cipherIn -> cipherIn.copyTo(output) }
            }
        }
        fileJson(target)
    }

    @JavascriptInterface
    fun openFile(path: String): String = wrap {
        val file = canonicalFile(path)
        require(file.isFile) { "Only regular files can be opened." }
        val uri = uriFor(file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mimeType(file))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.startActivity(Intent.createChooser(intent, "Open with"))
        JSONObject().put("opened", true)
    }

    @JavascriptInterface
    fun shareFile(path: String): String = wrap {
        val file = canonicalFile(path)
        require(file.isFile) { "Only regular files can be shared." }
        val uri = uriFor(file)
        val intent = Intent(Intent.ACTION_SEND)
            .setType(mimeType(file))
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.startActivity(Intent.createChooser(intent, activity.getString(org.archivio.app.R.string.share_file)))
        JSONObject().put("shared", true)
    }

    @JavascriptInterface
    fun openAllFilesAccessSettings(): String = wrap {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${activity.packageName}")
            }
            try {
                activity.startActivity(intent)
            } catch (_: Exception) {
                activity.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${activity.packageName}")
            })
        }
        JSONObject().put("opened", true)
    }

    @JavascriptInterface
    fun diagnostics(): String = wrap {
        JSONObject()
            .put("androidVersion", Build.VERSION.RELEASE)
            .put("sdkInt", Build.VERSION.SDK_INT)
            .put("manufacturer", Build.MANUFACTURER)
            .put("model", Build.MODEL)
            .put("allFilesAccess", hasAllFilesAccess())
            .put("externalStorageState", Environment.getExternalStorageState())
            .put("appFiles", activity.filesDir.absolutePath)
            .put("externalFiles", activity.getExternalFilesDir(null)?.absolutePath ?: JSONObject.NULL)
    }

    private fun wrap(block: () -> Any): String = try {
        JSONObject().put("ok", true).put("data", block()).toString()
    } catch (error: Throwable) {
        JSONObject()
            .put("ok", false)
            .put("error", error.message ?: error.javaClass.simpleName)
            .toString()
    }

    private fun root(label: String, file: File, icon: String): JSONObject =
        JSONObject()
            .put("label", label)
            .put("path", file.absolutePath)
            .put("icon", icon)
            .put("exists", file.exists())
            .put("canRead", file.canRead())
            .put("canWrite", file.canWrite())

    private fun recentFromMediaStore(root: File, cap: Int): JSONArray {
        val results = JSONArray()
        val rootPath = root.canonicalPath
        val uri = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(MediaStore.MediaColumns.DATA)
        val sort = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"

        try {
            activity.contentResolver.query(uri, projection, null, null, sort)?.use { cursor ->
                val dataIndex = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                if (dataIndex < 0) return@use
                while (cursor.moveToNext() && results.length() < cap) {
                    val rawPath = cursor.getString(dataIndex) ?: continue
                    val file = File(rawPath)
                    if (!file.exists() || !file.isFile || !file.canRead()) continue
                    val canonical = file.canonicalPath
                    if (canonical == rootPath || canonical.startsWith(rootPath + File.separator)) {
                        results.put(fileJson(file))
                    }
                }
            }
        } catch (_: Throwable) {
            return JSONArray()
        }

        return results
    }

    private fun publicDir(type: String): File? {
        val file = Environment.getExternalStoragePublicDirectory(type)
        return if (file.exists() || file.mkdirs()) file else null
    }

    private fun fileJson(file: File): JSONObject =
        JSONObject()
            .put("name", file.name.ifBlank { file.absolutePath })
            .put("path", file.absolutePath)
            .put("directory", file.isDirectory)
            .put("size", if (file.isFile) file.length() else JSONObject.NULL)
            .put("modified", file.lastModified())
            .put("hidden", file.isHidden)
            .put("canRead", file.canRead())
            .put("canWrite", file.canWrite())
            .put("mime", mimeType(file))
            .put("extension", file.extension.lowercase(Locale.ROOT))

    private fun parsePaths(pathsJson: String): List<String> {
        val array = JSONArray(pathsJson)
        return List(array.length()) { index -> array.getString(index) }
    }

    private fun canonicalFile(path: String): File = File(path).canonicalFile

    private fun childFile(parentPath: String, name: String): File {
        val cleaned = cleanName(name)
        require(cleaned.isNotBlank()) { "Name cannot be empty." }
        require(!cleaned.contains(File.separator)) { "Name cannot contain path separators." }
        return File(canonicalFile(parentPath), cleaned).canonicalFile
    }

    private fun cleanName(name: String): String = name.trim().replace('\u0000', '_')

    private fun safeSlug(value: String): String {
        val normalized = Normalizer.normalize(value, Normalizer.Form.NFKD)
            .replace(Regex("[^A-Za-z0-9._-]+"), "-")
            .trim('-', '.', '_')
            .lowercase(Locale.ROOT)
        return normalized.ifBlank { "website" }
    }

    private fun deleteRecursively(file: File): Boolean {
        if (file.isDirectory) file.listFiles()?.forEach { deleteRecursively(it) }
        return file.delete()
    }

    private fun copyRecursively(source: File, target: File) {
        if (source.isDirectory) {
            target.mkdirs()
            source.listFiles()?.forEach { child -> copyRecursively(child, uniqueChild(target, child.name)) }
        } else {
            target.parentFile?.mkdirs()
            FileInputStream(source).use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output) }
            }
            target.setLastModified(source.lastModified())
        }
    }

    private fun isInside(child: File, parent: File): Boolean {
        val childPath = child.canonicalPath
        val parentPath = parent.canonicalPath
        return childPath == parentPath || childPath.startsWith(parentPath + File.separator)
    }

    private fun uniqueChild(parent: File, preferredName: String): File {
        var candidate = File(parent, preferredName).canonicalFile
        if (!candidate.exists()) return candidate
        val base = preferredName.substringBeforeLast('.', preferredName)
        val ext = preferredName.substringAfterLast('.', "")
        var index = 2
        while (candidate.exists()) {
            val name = if (ext.isBlank() || base == preferredName) "$preferredName ($index)" else "$base ($index).$ext"
            candidate = File(parent, name).canonicalFile
            index += 1
        }
        return candidate
    }

    private fun walkLimited(root: File, cap: Int, results: JSONArray, matches: (File) -> Boolean) {
        if (results.length() >= cap || !root.canRead()) return
        if (matches(root)) results.put(fileJson(root))
        if (root.isDirectory) {
            root.listFiles()?.forEach {
                if (results.length() < cap) walkLimited(it, cap, results, matches)
            }
        }
    }

    private fun addZipEntry(zipOut: ZipOutputStream, source: File, basePath: String) {
        val relative = source.absolutePath.removePrefix(basePath).trimStart(File.separatorChar)
        val name = if (relative.isBlank()) source.name else relative
        if (source.isDirectory) {
            zipOut.putNextEntry(ZipEntry("$name/"))
            zipOut.closeEntry()
            source.listFiles()?.forEach { addZipEntry(zipOut, it, basePath) }
        } else {
            zipOut.putNextEntry(ZipEntry(name))
            FileInputStream(source).use { input -> input.copyTo(zipOut) }
            zipOut.closeEntry()
        }
    }

    private fun safeZipTarget(destination: File, entryName: String): File {
        val target = File(destination, entryName).canonicalFile
        require(target.path.startsWith(destination.canonicalPath + File.separator) || target.path == destination.canonicalPath) {
            "Archive contains an unsafe path."
        }
        return target
    }

    private fun mimeType(file: File): String =
        URLConnection.guessContentTypeFromName(file.name) ?: if (file.isDirectory) {
            "inode/directory"
        } else {
            "application/octet-stream"
        }

    private fun uriFor(file: File): Uri =
        FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)

    private fun isTextExtension(ext: String): Boolean = isEditableTextExtension(ext)

    private fun isEditableTextExtension(ext: String): Boolean =
        ext in setOf(
            "txt", "md", "markdown", "tex", "latex", "json", "xml", "html", "htm", "css", "js",
            "ts", "go", "cpp", "c", "h", "hpp", "kt", "java", "log", "csv", "yml", "yaml",
            "stp", "step", "stl", "obj", "svg", "sh", "py", "rb", "rs", "swift"
        )

    private fun isModelExtension(ext: String): Boolean =
        ext in setOf("stl", "step", "stp", "obj")

    private fun readUtf8BestEffort(file: File, limit: Int): String {
        val bytes = FileInputStream(file).use { input ->
            val buffer = ByteArray(min(file.length(), limit.toLong()).toInt())
            val count = input.read(buffer)
            if (count <= 0) ByteArray(0) else buffer.copyOf(count)
        }
        return bytes.toString(Charsets.UTF_8)
    }

    private fun previewModel(file: File, limit: Int): String {
        val ext = file.extension.lowercase(Locale.ROOT)
        val text = readUtf8BestEffort(file, min(limit, 512 * 1024))
        return if (text.any { it.code == 0 }) {
            "3D model: ${file.name}\nFormat: $ext\nSize: ${file.length()} bytes\n\nBinary model preview is not rendered yet, but the file can be shared or opened outside."
        } else {
            text
        }
    }

    private fun extractDocxText(file: File, limit: Int): String {
        var result = ""
        ZipInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
            var entry = input.nextEntry
            var found = false
            while (entry != null && !found) {
                if (!entry.isDirectory && entry.name == "word/document.xml") {
                    result = xmlToPlainText(input.readLimitedText(limit))
                    found = true
                }
                input.closeEntry()
                entry = input.nextEntry
            }
        }
        return result.ifBlank { "No readable DOCX text found." }
    }

    private fun extractPptxText(file: File, limit: Int): String {
        val slides = StringBuilder()
        ZipInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
            var entry = input.nextEntry
            while (entry != null && slides.length < limit) {
                if (!entry.isDirectory && entry.name.startsWith("ppt/slides/slide") && entry.name.endsWith(".xml")) {
                    slides.append(xmlToPlainText(input.readLimitedText(limit - slides.length))).append("\n\n")
                }
                input.closeEntry()
                entry = input.nextEntry
            }
        }
        return slides.toString().trim().ifBlank { "No readable PPTX text found." }
    }

    private fun BufferedInputStream.readLimitedText(limit: Int): String {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var remaining = limit
        while (remaining > 0) {
            val read = read(buffer, 0, min(buffer.size, remaining))
            if (read <= 0) break
            output.write(buffer, 0, read)
            remaining -= read
        }
        return output.toByteArray().toString(Charsets.UTF_8)
    }

    private fun ZipInputStream.readLimitedText(limit: Int): String {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var remaining = limit
        while (remaining > 0) {
            val read = read(buffer, 0, min(buffer.size, remaining))
            if (read <= 0) break
            output.write(buffer, 0, read)
            remaining -= read
        }
        return output.toByteArray().toString(Charsets.UTF_8)
    }

    private fun xmlToPlainText(xml: String): String =
        xml.replace(Regex("<[^>]+>"), " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun wrapSite(title: String, body: String): String {
        val cleanTitle = escapeHtml(title.ifBlank { "Website" })
        return """
            <!doctype html>
            <html lang="en">
            <head>
                <meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>$cleanTitle</title>
                <style>
                    :root { color-scheme: light dark; font-family: system-ui, sans-serif; }
                    body { max-width: 920px; margin: 0 auto; padding: 32px 18px; line-height: 1.55; }
                    img, video { max-width: 100%; height: auto; border-radius: 8px; }
                    pre { overflow: auto; padding: 16px; border-radius: 8px; background: rgba(127,127,127,.14); }
                    a { color: #157a80; font-weight: 700; }
                </style>
            </head>
            <body>
                <main>
                    <h1>$cleanTitle</h1>
                    $body
                </main>
            </body>
            </html>
        """.trimIndent()
    }

    private fun escapeHtml(value: String): String =
        value.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")

    private fun escapeAttr(value: String): String = escapeHtml(value)

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, 180_000, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(key, "AES")
    }

    private fun hasAllFilesAccess(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

    private fun FileInputStream.readNBytesCompat(count: Int): ByteArray {
        val buffer = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = read(buffer, offset, count - offset)
            require(read > 0) { "Unexpected end of file." }
            offset += read
        }
        return buffer
    }
}
