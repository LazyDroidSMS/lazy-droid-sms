# phase-0004 — CI & build supply-chain hardening (F-07, F-08)

- Status: done
- Owner: executor
- Depends on: none
- Goal: Harden GitHub Actions workflows and `cloudflared` source build in `lazy-droid-sms` against supply-chain risks (F-07, F-08).
- Done when: All workflow files pin every GitHub Action to its exact 40-char commit SHA (with tag comment), `ci.yml` declares explicit `permissions: contents: read` and runs `:app:lintDebug`, `release.yml` builds `cloudflared` cleanly without sharing the mutable CI cache (or uses a release-only cache/fresh build), `build-cloudflared.sh` verifies the exact pinned commit SHA (`73fc76dfd2d2af8e9714d0b31fbb81b95e4f40df`) of `cloudflared` `2026.12.2`, and `pages.yml` & `dependency-submission.yml` are SHA-pinned too.
- Pattern to follow: `.github/workflows/ci.yml`, `.github/workflows/release.yml`, `.github/workflows/pages.yml`, `.github/workflows/dependency-submission.yml`, `scripts/build-cloudflared.sh`

## Context
- Exact verified commit SHAs (resolved 2026-12-31 from GitHub):
  - `actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7`
  - `actions/setup-java@d1374f8ac74474200d16ef8ecee22c7ae7a51880 # v6`
  - `gradle/actions/setup-gradle@e8fca55a592a1b6a1217db26eec54c8faaf5aceb # v6`
  - `gradle/actions/dependency-submission@e8fca55a592a1b6a1217db26eec54c8faaf5aceb # v6`
  - `actions/setup-go@d8cbb8045d7f43706b9177cceb36c1f91a6644d5 # v7`
  - `actions/cache@55cc8345863c7cc4c66a329aec7e433d2d1c52a9 # v6`
  - `actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9 # v7`
  - `actions/setup-node@8fccf151e3ba8038c300f83b40c8fd1e94f9c5ce # v7`
  - `actions/configure-pages@983d7736d9b0ae728b81ab479565c72886d7745b # v5`
  - `actions/upload-pages-artifact@184611a949513b20f61dfa428290541c8711cfdf # v5`
  - `actions/deploy-pages@368f82528645a54fb793d4d04e342629a3f51346 # v5`
  - `cloudflare/cloudflared` tag `2026.12.2` commit SHA: `73fc76dfd2d2af8e9714d0b31fbb81b95e4f40df`
- F-07 fixes:
  1. `ci.yml`: add top-level `permissions:\n  contents: read`; pin all Actions to the SHAs above; add `:app:lintDebug` to the `./gradlew` test/build step.
  2. `release.yml`: pin all Actions to the SHAs above; do NOT restore the mutable `cloudflared` cache shared with `ci.yml` — build `cloudflared` fresh from the SHA-verified source during releases so a poisoned CI cache cannot enter a signed release APK! (Keep the Robolectric cache or skip if unneeded; building `cloudflared` fresh on release tags is fast and eliminates shared-cache poisoning cleanly.)
  3. `pages.yml` and `dependency-submission.yml`: inspect them and pin all `uses:` Actions to the exact SHAs above (if any action isn't in the list above, escalate rather than guessing).
  4. `scripts/build-cloudflared.sh` and `scripts/cloudflared-commit.txt` (new file holding `73fc76dfd2d2af8e9714d0b31fbb81b95e4f40df`): after cloning/checking out `$CLOUDFLARED_VERSION`, verify `git -C "$WORK" rev-parse HEAD` equals `$CLOUDFLARED_COMMIT` (fail closed with a clear error if mismatched!). Also update `ci.yml`'s `cloudflared` cache key `hashFiles` to include `scripts/cloudflared-commit.txt`.
- Note: GitHub `v*` tag ruleset (F-08) is a repo setting configured by the planner via `gh api`, not a repo file.

## Scope
- In: `.github/workflows/ci.yml`, `.github/workflows/release.yml`, `.github/workflows/pages.yml`, `.github/workflows/dependency-submission.yml`, `scripts/build-cloudflared.sh`, `scripts/cloudflared-commit.txt`
- Out: `app/`, `backup/`, `updater/`, `design/`, `docs/`

## Sub-tasks
1. [done] Create `scripts/cloudflared-commit.txt` containing `73fc76dfd2d2af8e9714d0b31fbb81b95e4f40df` and update `scripts/build-cloudflared.sh` to verify `git -C "$WORK" rev-parse HEAD` matches it (failing closed on mismatch) — done when: `bash -n scripts/build-cloudflared.sh` passes and the SHA verification is present.
2. [done] Update `.github/workflows/ci.yml`: add `permissions: contents: read`, pin every `uses:` Action to its exact commit SHA, include `scripts/cloudflared-commit.txt` in the `cloudflared` cache key, and add `:app:lintDebug` to the Gradle command — done when: zero unpinned `uses:` tags remain in `ci.yml`.
3. [done] Update `.github/workflows/release.yml`, `.github/workflows/pages.yml`, and `.github/workflows/dependency-submission.yml`: pin every `uses:` Action to its exact commit SHA, and remove the shared `cloudflared` cache restore from `release.yml` so signed releases always build `cloudflared` from the SHA-verified source — done when: zero unpinned `uses:` tags remain across `.github/workflows/` and YAML syntax parses cleanly.

## Verify
```sh
bash -n scripts/build-cloudflared.sh && python3 -c "import glob, re, sys; files = sorted(glob.glob('.github/workflows/*.yml')); bad = [(f, l.strip()) for f in files for l in open(f) if 'uses:' in l and not re.search(r'@[0-9a-f]{40}\b', l)]; print('checked', len(files), 'workflows'); sys.exit('\n'.join(map(str, bad)) if bad else 0)" && ANDROID_HOME=/opt/homebrew/share/android-commandlinetools ./gradlew :app:lintDebug
```

## Escalate when
- Any workflow references a GitHub Action whose commit SHA is not listed in `## Context` → stop, set `Status: needs-human — reason: unknown Action SHA for <action>`
- `:app:lintDebug` fails on pre-existing lint errors → stop, set `Status: needs-human — reason: lintDebug failed: <details>`

## Log
- (append-only, one line per event)
- sub-task 1: added scripts/cloudflared-commit.txt; build-cloudflared.sh stops if the checked-out commit differs from it
- sub-task 2: ci.yml has read-only permissions, pinned actions, the commit file in the cache key, and :app:lintDebug
- sub-task 3 (partial): release.yml and dependency-submission.yml fully pinned; release.yml builds cloudflared without the shared cache; in pages.yml, checkout and deploy-pages pinned
- sub-task 3 stopped: setup-node@v7 and upload-pages-artifact@v5 in pages.yml have no SHA listed for their major; left unchanged
- planner answer: pin the current majors verified via GitHub API — actions/setup-node@8fccf151e3ba8038c300f83b40c8fd1e94f9c5ce # v7 and actions/upload-pages-artifact@184611a949513b20f61dfa428290541c8711cfdf # v5; returned phase-0004 and sub-task 3 to [todo] and resumed sub-low-gw-p4
- sub-task 3: pinned setup-node v7 and upload-pages-artifact v5 in pages.yml; every action in every workflow is now pinned
- phase done: all sub-tasks done, Verify passed

## Evidence
- (append-only: command → observed result)
- `bash -n scripts/build-cloudflared.sh` → exit 0
- build-cloudflared.sh in a temp copy, listed commit → exit 0, arm64-v8a and armeabi-v7a libraries built; with CLOUDFLARED_COMMIT set to zeros → exit 1 with the mismatch error, nothing built
- `git ls-remote` for every SHA in Context → all match their upstream tags
- Ruby YAML.load_file on all 4 workflows → parsed; not run on GitHub
- Verify, pin check → exit 1: pages.yml `actions/setup-node@v7` and `actions/upload-pages-artifact@v5` are unpinned; no others
- Verify, `./gradlew :app:lintDebug` (run on its own) → exit 0, BUILD SUCCESSFUL, 0 errors; mostly UP-TO-DATE, as no app code changed
- after the planner's answer: all 19 `uses:` lines in the 4 workflows match a SHA and tag listed in Context; all 4 files parse as YAML (Ruby)
- Verify, full command → exit 0: `checked 4 workflows`, BUILD SUCCESSFUL, 0 lint errors (134 of 135 tasks up to date, as no app code changed)
- not checked: the workflows have not run on GitHub
