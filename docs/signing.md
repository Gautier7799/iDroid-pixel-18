# Signing

Every APK this project ships is signed with one key, and only one. Android compares the
certificate of an APK with the certificate of the installed app: the same key is an update that
keeps the app's data, a different key is a different app that cannot be installed over it.

Before this rule existed, `scripts/build-apk.sh` made a key when it found none, so every CI run
had its own identity. The releases `61e1779`, `7727cdd` and `abcf265` carry three different
certificates, and none of their private keys was kept.

## The key

Made once, on a machine that keeps the backup, outside the repository:

```sh
mkdir -p ~/pixdroid-key && cd ~/pixdroid-key
/path/to/iDroid-pixel-18/scripts/make-signing-key.sh
```

It writes `pixdroid-signing.jks` and prints the certificate's SHA-256. That file and its password
are the app's identity: two copies, off the machine, never in the repository.

## The repository

| Name | Kind | What it holds |
|---|---|---|
| `ANDROID_KEYSTORE` | secret | the keystore, base64 |
| `ANDROID_KEYSTORE_PASSWORD` | secret | its password |
| `ANDROID_KEY_PASSWORD` | secret | the key's password, when it differs |
| `ANDROID_KEY_ALIAS` | secret | the alias, `pixdroid` |
| `SIGNING_CERT_SHA256` | variable | the certificate's SHA-256, public |

The keystore is PKCS12: one password for the store and the key, so `ANDROID_KEYSTORE_PASSWORD`
and `ANDROID_KEY_PASSWORD` hold the same value. Set both, not one: `apk.yml` passes each to
`build-apk.sh` separately.

```sh
base64 < pixdroid-signing.jks | tr -d '\n' | gh secret set ANDROID_KEYSTORE
gh secret set ANDROID_KEYSTORE_PASSWORD      # paste when asked; never on the command line
gh secret set ANDROID_KEY_PASSWORD           # the same value
gh secret set ANDROID_KEY_ALIAS --body pixdroid
gh variable set SIGNING_CERT_SHA256 --body "AA:BB:..."   # the SHA-256 the script printed
```

## What CI enforces

- `apk.yml` fails at **Signing key** when `ANDROID_KEYSTORE` is missing: no build is signed with
  a key made for the run.
- `scripts/build-apk.sh` fails instead of making a key when `PIXDROID_REQUIRE_KEY=1`, which CI sets.
- `apk.yml` fails at **Signature** when the APK's certificate is not `SIGNING_CERT_SHA256`, before
  anything is uploaded or published.
- `apk-linux.yml` enforces the same two gates, so the Linux package cannot ship with a key made
  for the run either.
- `.gitignore` refuses `*.jks`, `*.keystore` and `pixdroid-signing.jks`, and
  `make-signing-key.sh` refuses to write a keystore into a directory where git would track it.

A local build without the secret still makes a throwaway key, so development works; that APK is
not published and installs over nothing.
