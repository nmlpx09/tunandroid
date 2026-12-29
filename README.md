# Chaos Tunnel

Native Java Android client for the Linux [tundriver / tnet server](https://github.com/nmlpx09/tundriver). Android 9.0+; no root, native libraries or runtime dependencies. The Linux machine runs the server; the Android phone connects as a VPN client.

The app follows the phone's system light or dark appearance, including text, controls, dialogs and system bars.

The app forwards IPv4 TUN packets as encrypted, authenticated UDP datagrams. Version 1.6 matches the local tundriver encryption update based on commit `03f864a` (the change is not yet committed upstream; the SHA-256 of `crypt/impl.c` is `6a415d4c4e736ee601fa931ae0b1dee10395ed799279ad880a2b5d70fadc3353`). The wire format is `nonce[12] | tag[16] | ciphertext`; key derivation uses the full 32-byte digest of the UTF-8 tunnel key, with no additional authenticated data. A fresh nonce is generated for each outgoing packet. Version 1.6 requires the updated server and is incompatible with the protocol used by app versions 1.3–1.5, despite the unchanged packet layout. There is no handshake or replay protection. HTTPS remains necessary for sensitive traffic. IPv6 is blocked while the tunnel is active.

## Build and install

Open this `tunandroid` folder in Android Studio, install Android SDK platform 35 and build tools 35.0.0, and allow Gradle sync. Use JDK 17 or 21. Alternatively, point `ANDROID_HOME` to your SDK and run:

```sh
./gradlew assembleDebug lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows use `gradlew.bat`. The debug APK is signed for local installation. Configure a private release signing key before distributing a release build.

## Start the Linux server

Set up the server on a Linux machine using the [tundriver instructions](https://github.com/nmlpx09/tundriver#build--install):

```sh
git clone https://github.com/nmlpx09/tundriver.git
cd tundriver
make server
sudo make install_module
sudo make install_modprobe
sudo make install_server
sudo tun c
```

Before running `sudo tun c`, configure the server UDP port and shared key in `/etc/modprobe.d/tnet.conf` as described in the tundriver instructions; keep the file owned by root with mode `0600`. The `install_modprobe` target overwrites this file with a template, so preserve existing settings when updating. Configure the tunnel subnet in the deployment. Permit the chosen UDP port in the host and cloud firewalls, and forward it to the server if it is behind a router. If the host's forwarding policy drops traffic, permit forwarding from the tunnel interface to the outbound interface and established return traffic.

## Connect the phone

On first launch, set and confirm an app PIN of 4–12 digits. Unlock uses a masked input window with a shuffled numeric keypad. Digits stay in place while typing and are reshuffled for each new attempt and after an incorrect PIN. Clear and backspace buttons edit the input without opening the system keyboard. Existing passwords remain unchanged; profiles created before PIN setup can use **Use existing text password** for passwords containing letters or symbols. The app PIN is separate from the tunnel key.

Press the system Back button or complete the Back gesture from the main screen to lock the app and return to PIN entry. The VPN keeps running, and form edits are restored after unlocking with the key hidden. Back from the locked screen follows normal system navigation.

An optional **Emergency PIN** can be set, changed or disabled from the **⋮** menu after unlocking. Set and confirm 4–12 digits different from the normal app PIN or password. Entering this PIN on the lock screen immediately requests VPN shutdown and clears the app's private data, including the tunnel profile, key, both PINs and cached files, without another confirmation. Android closes the app during the reset; the next launch starts PIN setup again. Exported files saved outside the app remain. The emergency PIN is never included in configuration exports.

1. Enter the server's reachable numeric IPv4 address. Hostnames and IPv6 endpoints are not supported.
2. Set the matching UDP port.
3. Give the phone an unused address in the configured tunnel subnet.
4. Enter an IPv4 DNS resolver reachable through the server, an MTU (576–1444, default 1444), and the matching tunnel key. Existing profiles with MTU 1440 remain valid.
5. Tap **Connect**, acknowledge the protocol notice, and approve Android's VPN request. One press tries up to 100 new connections until Internet access is verified. Notification permission is optional; granting it makes the foreground VPN notification visible in the drawer.
6. Open an HTTPS website. Check that received bytes increase and the website sees the Linux server's public IP.

Connect tries at most 100 new VPN sessions per press. The status shows the attempt number, and the same button becomes **Cancel** while connecting and **Disconnect** after success. Each attempt must receive a DNS response from the configured resolver and complete a certificate-verified HTTPS request to `one.one.one.one` (`1.1.1.1`), with both sockets explicitly bound to that attempt's VPN. The first successful session is kept connected. After 100 failures the service disconnects; another press starts a new bounded series. Cancel, the notification's Disconnect action, and VPN permission revocation stop the search. Searching runs in the foreground service and continues if the activity is closed or locked. A successful check is not continuous monitoring of the connection. The foreground notification or app can disconnect the VPN. Profiles are saved privately on the phone. A process restart does not reconnect automatically; always-on VPN is disabled. After switching between Wi-Fi and cellular, disconnect and reconnect if traffic stalls.

## Export and import configuration

After unlocking the app, open the **⋮** menu at the top right and choose **Export configuration** to save the current form as a versioned JSON file with Android's file picker. All fields must be valid. The file includes the tunnel key in plain text: keep it private. The app password and protocol consent are excluded.

If Android restarts the app while the file picker is open, unlock the app again to finish the pending export. Invalid settings are reported with the field that needs correction.

Pending imports also resume after unlocking if Android restarts the app during file selection. The selected profile is read only after unlocking and still requires confirmation before replacing settings. Locking the app manually cancels an unfinished import.

Choose **Import configuration** from the same menu while disconnected to select a file and confirm replacement of the saved tunnel profile. The import menu item is disabled while the VPN is active or stopping. Invalid, unsupported or oversized files (over 64 KiB) leave settings unchanged. Import does not connect the VPN or change the app password.

## Verification

```sh
./tests/run.sh
./gradlew assembleDebug lintDebug
```

The standalone JDK tests check independent wire-format vectors (including a UTF-8 key), authentication/tampering rejection, protocol framing, packet round trips for every size from 1 to 1444 bytes, recovery after rejected packets, truncated/malformed IPv4 rejection, destination filtering and invalid configuration rejection. They also check keypad permutations, input masking, editing, length limits and reshuffling between attempts. The vectors were generated with Python cryptography/OpenSSL using the server's key derivation and framing. No Android SDK is needed for these tests.

`PacketCodecTest` in `app/src/androidTest` checks the same independent vectors, damaged-packet rejection, recovery and every supported packet length using the Android device's cryptographic provider. It also verifies rejection of the previous protocol. Run this class with the instrumentation runner after installing the app and a test APK signed with the same certificate; these tests do not read settings or start a VPN.

Device checks should cover: VPN consent, Wi-Fi/cellular forwarding, DNS, IPv6 blocking, notification disconnect, reconnect, permission revocation, and unreachable-server behavior. No live server connection or emulator test is included in the build checks.

## Release builds

```sh
./gradlew assembleRelease lintRelease
```

The output is `app/build/outputs/apk/release/app-release-unsigned.apk`. Sign it with your own Android release key before installation or distribution. Keep signing keys and passwords outside Git; local keystores and signing configuration files are ignored. Updates must use the same signing certificate as the installed version.

## GitHub Actions

[Android checks](.github/workflows/android.yml) runs protocol tests, builds both variants and runs Android lint on pushes to `main`, pull requests and manual runs. It saves a debug APK and an unsigned release APK as workflow artifacts. CI does not require signing credentials.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) for the development checks and device test expectations.

## License

GPL-2.0, matching the tundriver server. See [LICENSE](LICENSE).
