# Contributing to kiviTunerOBD

## Engineering Standards

1. Keep `kiviTunerOBD` strictly independent from desktop repositories.
2. Never copy source code or undocumented asset databases from external reference repositories. Implement OBD-II protocols cleanly from SAE J1979, ISO 15765-2, and SAE J2012 specifications.
3. Never commit keystores, signing passwords, API tokens, `local.properties`, or personal vehicle logs.
4. Keep dependencies minimal; justify APK size, runtime memory, and license impact before adding any library.
5. Run `./scripts/development/verify_local.sh` before opening a pull request.
