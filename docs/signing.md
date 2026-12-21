# Signing

Every APK this project ships is signed with one key, and only one. Android compares the
certificate of an APK with the certificate of the installed app: the same key is an update that
keeps the app's data, a different key is a different app that cannot be installed over it.

Before this rule existed, `scripts/build-apk.sh` made a key when it found none, so every CI run
had its own identity. The releases `61e1779`, `7727cdd` and `abcf265` carry three different
certificates, and none of their private keys was kept.

## The key

Made once, on a machine that keeps the backup. The script puts it in `~/.pixdroid-key` (mode 700)
unless `PIXDROID_KEY_DIR` names another directory, and never writes it where git would track it.

```sh
mkdir -p ~/.pixdroid-key && chmod 700 ~/.pixdroid-key
openssl rand -base64 32 > ~/.pixdroid-key/password && chmod 600 ~/.pixdroid-key/password
PIXDROID_STORE_PASS_FILE=~/.pixdroid-key/password \
  /path/to/iDroid-pixel-18/scripts/make-signing-key.sh
```

The password is generated once and never printed: it is read by `keytool` from that file
(`-storepass:file`), so it never reaches the command line, the shell history, or the output.
Without `PIXDROID_STORE_PASS_FILE`, keytool asks for it instead.

It writes `pixdroid-signing.jks` and prints the certificate's SHA-256. That file and its password
are the app's identity: two copies, off the machine, never in the repository.

## On Termux

```sh
pkg install openjdk-17 gh
git clone https://github.com/Gautier7799/iDroid-pixel-18 && cd iDroid-pixel-18
sh scripts/make-signing-key.sh          # asks for a password; prints the SHA-256
```

The script writes `pixdroid-signing.jks` with mode 600, refuses to overwrite an existing one, and
never takes the password on its command line, so it does not reach the shell history.

## Backup and restore

The keystore and its password are the app's identity. Copy the file to two places that are not
this phone (a password manager's file attachment, an encrypted drive, a second device):

```sh
cp pixdroid-signing.jks /path/to/backup/pixdroid-signing.jks
# and keep the password in the password manager, not next to the file
```

Restore, on any machine:

```sh
cp /path/to/backup/pixdroid-signing.jks .
keytool -list -v -keystore pixdroid-signing.jks -alias pixdroid | grep SHA256
# the SHA-256 must equal SIGNING_CERT_SHA256, or the backup is not the one in use
```

Losing both copies means no future build installs over the last one; nothing can recover it.

## Checking the key before it becomes the identity

```sh
PIXDROID_STORE_PASS=... scripts/check-signing-key.sh pixdroid-signing.jks pixdroid "<SHA-256>"
```

It opens the keystore with the password, prints its SHA-256 and fails when it is not the value
you declared. Run it where the keystore lives, before adding the secrets: a secret holding the
wrong file or a mistyped password otherwise fails a release build, not this check.

## Checking that a build carries it

```sh
apksigner verify --print-certs Pixdroid-abc1234.apk | grep SHA-256
python3 scripts/check-apk-signature.py --apk Pixdroid-abc1234.apk --expect "$(gh variable get SIGNING_CERT_SHA256)"
```

The same check runs in `apk.yml` as **Signature**, before anything is uploaded.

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
