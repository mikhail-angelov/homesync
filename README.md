# HomeSync for Android

[Download the APK](https://github.com/mikhail-angelov/homesync/releases/latest/download/app-release.apk) · [Release history](https://github.com/mikhail-angelov/homesync/releases) · [Russian README](README.ru.md)

HomeSync keeps one folder on your Android phone in sync with one or more computers running [Syncthing](https://syncthing.net/). It connects directly over Wi-Fi by default. You can also enable mobile data. The app runs on ARM64 devices with Android 10 or later. The current interface is in Russian.

**Changes and deletions sync both ways.** Start with a separate folder containing copies of a few files. Keep a backup of anything you cannot afford to lose.

## Install

Download `app-release.apk` from [GitHub Releases](https://github.com/mikhail-angelov/homesync/releases). The release also includes a signed Android App Bundle for stores and a `SHA256SUMS` file. To verify the APK on macOS, save the APK and the checksum file in the same directory. Run the following command there.

```sh
grep '  app-release.apk$' SHA256SUMS | shasum -a 256 -c -
```

Updates signed with the same key preserve your settings. If you have a debug build, Android will refuse an in-place update with the release certificate. Before uninstalling anything, finish syncing, back up your files, and record your folder ID and paired devices. Removing the app deletes its private configuration and device keys. You will need to pair the phone again unless you have migrated those keys.

## Pair your first computer

1. Connect the phone and computer to the same Wi-Fi network. On the computer, open the [local Syncthing interface](http://127.0.0.1:8384/) and choose **Actions → Show ID**.
2. In HomeSync, scan the QR code or paste the device ID. If local discovery is blocked, enter the computer’s LAN IPv4 address and optional port, such as `192.168.1.10:22000`. Tap **Connect**.
3. Grant storage access. The native sync engine needs filesystem paths to watch for changes and update nested folders. Android 10 uses storage permissions. Android 11 and later use **All files access**. Allow local network access and notifications if prompted. The camera is optional and used only to scan the QR code.
4. On the computer, compare the phone’s ID with the one displayed in HomeSync. Accept the pairing request or add the phone manually. Share the folder with the phone in Syncthing’s **Sharing** tab. Scanning the QR code alone does not grant file access.
5. On the phone, select the offered folder. Keep `Download/Sync` or choose a different location in internal storage. Tap **Start sync**. Existing files in the selected folder will also sync to the computer.

HomeSync shares the same folder with each computer you add. Syncthing matches folders by folder ID, so the directory names can differ.

## Manage sync

The **Sync** tab shows transfer status, local file count and size, available storage, and connected devices. The progress percentage covers the entire folder by size. During uploads, it reflects the peer with the most data left to receive.

- Use the button below the progress bar to pause or resume. The circular arrows at the top right trigger a local scan.
- To move the folder, wait for sync to finish and choose **Change → Choose folder → Move files**. Pick an empty folder in primary internal storage, outside the existing folder. HomeSync moves the contents and the `.stfolder` marker together. The computer’s directory stays in place. If Android refuses the move, HomeSync will not start syncing an empty folder.
- To disconnect a computer, use the menu next to its name. Disconnecting leaves the files in place. Avoid running two Syncthing clients on the same local folder.

## Browse files

Open the **Files** tab to browse while sync continues. Tap a folder to enter it. Use the up arrow to go back one level or tap the folder title to return to the root. Search covers subfolders. Sort by name, size, or date. Folder sizes include visible files in nested folders and exclude hidden files and the Syncthing archive.

Tap a file to open it in another app with read-only access. Long-press an item or open its menu for details and **Delete everywhere**. HomeSync asks for confirmation and protects folders containing hidden or service files from deletion in the browser.

The folder uses Syncthing’s [Send & Receive](https://docs.syncthing.net/users/foldertypes.html) mode. Changes made in other file managers also propagate, including deletions. Offline changes sync when the connection resumes. Keep the `.stfolder` directory intact.

## Network and privacy

HomeSync runs a foreground service with a notification until you pause it. Start sync manually after rebooting the phone.

On Wi-Fi the app uses local discovery and direct connections on private IPv4 networks. The phone listens on port `22001`. Local discovery broadcasts the device ID and network addresses on the LAN.

**Mobile data** is off by default. Turning it on allows all paired computers to sync over cellular, including in the background and while roaming. On the computer, enable global discovery, keep the phone’s address set to `dynamic`, and make sure its allowed networks include the cellular connection.

On cellular, Syncthing uses global discovery and NAT traversal. Discovery servers receive device IDs and network addresses. STUN servers see the public IP address and port. File data travels directly between paired devices over an encrypted connection. Relays are disabled in HomeSync. If the two networks prevent a direct connection, changes wait until a connection is possible. Returning to Wi-Fi restores local discovery.

## Build from source

Use JDK 17 or 21, Android SDK Platform 37.0, and Android SDK Build Tools 37.0.0. Set `ANDROID_HOME` or define `sdk.dir` in your local `local.properties`.

```sh
./gradlew :app:lintDebug :app:assembleDebug
```

Gradle downloads `libsyncthingnative.zip` from [Syncthing-Fork v2.2.0.2](https://github.com/researchxxl/syncthing-android/releases/tag/v2.2.0.2) on the first build and verifies its SHA-256 digest before extraction. For offline builds, prepopulate the Gradle cache and place the archive at `vendor/libsyncthingnative.zip`. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

CI runs on pull requests and pushes to `master`. A version tag matching `v` plus the app’s version name triggers a separate [release workflow](.github/workflows/release.yml). It builds the APK and AAB without signing credentials, signs them in a separate job, verifies both certificates, and publishes them with checksums.

Additional documents in Russian include the [publishing guide](docs/publishing.md), [RuStore and AppGallery listings](store/README.md), and [privacy notice](docs/privacy/index.html).

## License

HomeSync is an independent Syncthing client. Its own code is available under the [MIT License](LICENSE). The app includes [Syncthing](https://github.com/syncthing/syncthing/tree/4c7658921531133bfcb7f73679bf4263555d5332) under MPL 2.0 and components under Apache 2.0. See the [third-party notices and source links](app/src/main/assets/NOTICE.txt).
