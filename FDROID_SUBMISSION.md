# Publishing Archivio To F-Droid

Archivio cannot be published to the official F-Droid catalog directly from this Mac. F-Droid builds apps from public source repositories after metadata review in the `fdroiddata` repository.

Official docs:

- F-Droid submission guide: https://f-droid.org/docs/Submitting_to_F-Droid_Quick_Start_Guide/
- F-Droid metadata reference: https://f-droid.org/docs/Build_Metadata_Reference/

## What Is Ready Locally

- Android app source code.
- GPL-3.0-or-later license.
- Privacy policy with no ads, analytics, trackers, Google Play Services, or `INTERNET` permission.
- Fastlane metadata in `fastlane/metadata/android/en-US/`.
- Draft F-Droid metadata in `metadata/org.archivio.app.yml`.
- GitHub Actions debug build workflow.

## What You Need Before F-Droid Can Accept It

- A public Git repository for this project.
- A real issue tracker URL.
- A tagged release, for example `v0.1.0`.
- `metadata/org.archivio.app.yml` pointing to the real public repository URL.
- A fork of F-Droid's `fdroiddata` repository.

## Step 1: Put Archivio On GitHub Or GitLab

From this folder:

```sh
cd /Users/daisy/Downloads/Archivio
git init
git add .
git commit -m "Initial Archivio release"
git branch -M main
git remote add origin https://github.com/richardjiangs/Archivio.git
git push -u origin main
```

If you choose a different GitHub account or repository name, use that repository URL instead.

## Step 2: Tag The Release

```sh
git tag v0.1.0
git push origin v0.1.0
```

The tag must match the F-Droid metadata `commit:` value.

## Step 3: Edit The F-Droid Metadata

Open:

```text
metadata/org.archivio.app.yml
```

Confirm these fields point to the public repository:

```yaml
SourceCode: https://github.com/richardjiangs/Archivio
IssueTracker: https://github.com/richardjiangs/Archivio/issues
Repo: https://github.com/richardjiangs/Archivio.git
commit: v0.1.0
```

Then commit and push that metadata change to your Archivio repository.

## Step 4: Fork F-Droid Data

1. Create a GitLab account if you do not already have one.
2. Open `https://gitlab.com/fdroid/fdroiddata`.
3. Click Fork.
4. Clone your fork:

```sh
git clone https://gitlab.com/YOUR_GITLAB_USERNAME/fdroiddata.git
cd fdroiddata
```

## Step 5: Add Archivio Metadata To F-Droid Data

Copy the metadata file:

```sh
cp /Users/daisy/Downloads/Archivio/metadata/org.archivio.app.yml metadata/org.archivio.app.yml
```

Install F-Droid server tools if needed:

```sh
brew install fdroidserver
```

Run checks:

```sh
fdroid rewritemeta org.archivio.app
fdroid lint org.archivio.app
fdroid build org.archivio.app
```

If the local build is too heavy or fails because your Mac is missing an F-Droid build dependency, still run `fdroid lint` and let F-Droid's GitLab CI run the full build.

## Step 6: Open The New App Merge Request

```sh
git checkout -b add-archivio
git add metadata/org.archivio.app.yml
git commit -m "Add Archivio"
git push -u origin add-archivio
```

Then open a merge request from your fork to:

```text
https://gitlab.com/fdroid/fdroiddata
```

Use a title like:

```text
Add Archivio
```

Add the `New App` label if GitLab lets you choose labels.

## Step 7: Answer F-Droid Review

F-Droid maintainers may ask about:

- Why `MANAGE_EXTERNAL_STORAGE` is needed. Answer: Archivio is a file manager and needs broad storage access to browse/manage user-selected files.
- Whether the app has network access. Current answer: no, Archivio has no `INTERNET` permission.
- Whether there are ads, analytics, trackers, or Google Play Services. Current answer: no.
- Whether the Gradle/Android SDK versions build on F-Droid infrastructure.
- Whether release tags are stable and source-only.

## Step 8: Wait For F-Droid Publishing

After the merge request is accepted, F-Droid's infrastructure builds and publishes the app. It will not appear instantly. It can take time after merge before users see it in the F-Droid client.
