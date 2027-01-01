# Security

## Reporting an issue

Report security problems privately through
[GitHub's vulnerability reporting](https://github.com/twinksoftware/gearslip/security/advisories/new),
not in a public issue. Say which version you use and how to reproduce the problem.

## How Gearslip checks an update

Gearslip updates itself from this repository's GitHub releases. Before it installs one:

- It asks GitHub for the release over HTTPS.
- It downloads only an APK whose address is on `github.com`, under this repository's releases.
- It checks the file's size and SHA-256 against what GitHub lists for it.
- It checks that the APK is signed with the same key as the Gearslip on your phone. Android
  checks this again when it installs.

Automatic installation is off unless you turn it on. When it is on, Gearslip installs only on
an unmetered network with no car connected, and only after a wait. The wait is 3 days unless
you choose none, 1, 7, or 14. It counts from the release's publication or the APK's last
change, whichever is later, so an APK swapped into an old release waits again. Time spent as a
pre-release counts. An update you install yourself does not wait; Gearslip shows how old the
release is.

## How releases are built and signed

[release.yml](.github/workflows/release.yml) builds each release on GitHub Actions when a `v*`
tag is pushed. The job runs in an environment named `release`, which holds the signing key as
secrets. The repository's settings, which the workflow file does not show, let only admins
push those tags, give the environment only to those tags, and hold the job until the
maintainer approves it. Each release starts as a pre-release.

## What this does not protect against

- **A taken-over admin or maintainer account.** It can change the settings above, approve its
  own build, and publish a release signed with the real key. The wait only gives someone time
  to notice and pull that release.
- **Bad code that nobody notices.** A harmful change in Gearslip, in a library it builds with,
  or in an action the release workflow uses would be signed like any other. The workflow names
  its actions by version tag, not by commit.
- **The SHA-256 by itself.** It comes from GitHub, as the file does, so it catches damage, not
  someone who controls the release. The signing key is the check that does not rest on GitHub,
  and it helps only while the key stays secret.
- **A first install.** Gearslip cannot check the copy you install by hand. Check its
  certificate as the [README](README.md#verify-your-download) describes.
- **A wrong clock.** The phone's clock measures the wait.
