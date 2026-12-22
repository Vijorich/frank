---
name: Bug report
about: Something is broken or crashes
labels: bug
---

**App version and build number** (Settings → About):

**Device and Android version** (model + OS version):

**App language** (English/Russian/system):

**What happened?** Steps to reproduce, what you expected, what happened instead.

**Crash log / logcat** (Frank ships no crash reporter): after a crash, use
Settings → About → Share crash log to export the last local report (`version`,
`versionCode` and `build` are in its header). Release stack traces are
R8-obfuscated — attach the shared file as-is; the maintainer retraces it with
the matching `mapping-vX.Y.Z.txt.gz` from the release page. For a live trace,
connect via USB, run `adb logcat`, reproduce the crash, and paste the lines
around the stack trace.

**Did it reproduce after a restart/reinstall?** Note: a reinstall deletes all
local data; export a backup from Settings → Diary and data first.

Anything else: was a provider/LLM configured, was Health Connect or a reminder
involved, was it after a restore or import?

Please do not paste provider API keys or private chat/health data.
