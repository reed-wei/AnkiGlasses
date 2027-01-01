#!/usr/bin/env bash
set -euo pipefail

fail() { echo "::error::$*" >&2; exit 1; }

latest_tag() {
  gh api --paginate "repos/$GITHUB_REPOSITORY/releases" \
    --jq '.[] | select(.draft == false) | .tag_name' |
    awk '/^v1\.0(\.[1-9][0-9]*)?$/' | sort -V | tail -n 1
}

asset_name=AnkiGlasses.apk
case "${1:-}" in
  plan)
    tag=$(latest_tag)
    [[ -n "$tag" ]] || fail "No published v1.0-series release found"
    git fetch --tags origin
    git merge-base --is-ancestor "$tag" HEAD || fail "$tag is not an ancestor of this run's source"
    if git diff --exit-code --quiet "$tag" HEAD -- \
        app/src/main app/src/debug app/build.gradle.kts app/G2-NOTICE.txt \
        build.gradle.kts settings.gradle.kts gradle.properties gradle gradlew; then
      echo "No APK source changes since $tag."
      echo 'build=false' >> "$GITHUB_OUTPUT"
    else
      [[ "$?" == 1 ]] || fail 'Unable to compare APK source'
      patch=0
      if [[ "$tag" != v1.0 ]]; then patch=${tag#v1.0.}; fi
      {
        echo 'build=true'
        echo "version=1.0.$((patch + 1))"
        echo "version_code=$((patch + 2))"
      } >> "$GITHUB_OUTPUT"
    fi
    ;;
  sign)
    [[ -n "${ANKIGLASSES_KEYSTORE_BASE64:-}" ]] ||
      fail 'Set the ANKIGLASSES_KEYSTORE_BASE64 Actions secret to the original v1.0 debug keystore.'
    umask 077
    keystore=$(mktemp)
    trap 'rm -f "$keystore"' EXIT
    printf '%s' "$ANKIGLASSES_KEYSTORE_BASE64" | base64 --decode > "$keystore"
    unset ANKIGLASSES_KEYSTORE_BASE64
    tools="$ANDROID_HOME/build-tools/36.0.0"
    apk="$RUNNER_TEMP/$asset_name"
    "$tools/apksigner" sign --ks "$keystore" --ks-key-alias androiddebugkey \
      --ks-pass pass:android --key-pass pass:android --out "$apk" \
      app/build/outputs/apk/debug/app-debug.apk
    certs=$("$tools/apksigner" verify --print-certs "$apk")
    grep -Fxq 'Signer #1 certificate SHA-256 digest: d85e2962375a0c75534d46e49d30312c3a06f4725882cf8935b6a022d3571b79' \
      <<< "$certs" || fail 'APK signing certificate does not match v1.0'
    package=$("$tools/aapt" dump badging "$apk" | sed -n '/^package: /p')
    [[ "$package" == "package: name='com.example.ankiglasses' versionCode='$APK_VERSION_CODE' versionName='$APK_VERSION'"* ]] ||
      fail 'APK package or version does not match the release plan'
    ;;
  publish)
    tag="v$APK_VERSION"
    source=$(git rev-parse HEAD)
    local_digest=$(sha256sum "$RUNNER_TEMP/$asset_name" | cut -d ' ' -f 1)
    draft=$(gh api --paginate "repos/$GITHUB_REPOSITORY/releases" \
      --jq ".[] | select(.tag_name == \"$tag\" and .draft == true) | .id")
    if [[ -z "$draft" ]]; then
      gh release create "$tag" --draft --prerelease --target "$source" \
        --title "AnkiGlasses $tag" --notes "Weekly Android build from \`$source\`."
    else
      gh release edit "$tag" --target "$source" --notes "Weekly Android build from \`$source\`."
    fi
    gh release upload "$tag" "$RUNNER_TEMP/$asset_name" --clobber
    remote_digest=$(gh api --paginate "repos/$GITHUB_REPOSITORY/releases" \
      --jq ".[] | select(.tag_name == \"$tag\" and .draft == true) |
            .assets[] | select(.name == \"$asset_name\" and .state == \"uploaded\") | .digest")
    [[ "$remote_digest" == "sha256:$local_digest" ]] || fail 'Uploaded APK checksum does not match'
    gh release edit "$tag" --draft=false
    ;;
  readme)
    tag=$(latest_tag)
    [[ -n "$tag" ]] || fail 'No published APK release found'
    asset=$(gh api "repos/$GITHUB_REPOSITORY/releases/tags/$tag" \
      --jq ".assets[] | select(.name == \"$asset_name\" and .state == \"uploaded\")")
    url=$(jq -r .browser_download_url <<< "$asset")
    digest=$(jq -r .digest <<< "$asset")
    [[ "$url" == "https://github.com/$GITHUB_REPOSITORY/releases/download/$tag/$asset_name" &&
       "$digest" =~ ^sha256:[0-9a-f]{64}$ ]] || fail "Missing verified APK metadata for $tag"
    # Use current main so a release never rolls back documentation pushed during the build.
    git fetch origin main
    git switch --detach FETCH_HEAD
    python3 - "$tag" "$url" "${digest#sha256:}" <<'PY'
from pathlib import Path
import re
import sys

tag, url, digest = sys.argv[1:]
readme = Path("README.md")
text = readme.read_text(encoding="utf-8")
updated, count = re.subn(
    r"(?m)^- \[AnkiGlasses APK \([^\n]*\)\]\([^\n]*\)\n- \*\*APK SHA-256:\*\* `[0-9a-f]{64}`$",
    lambda _: f"- [AnkiGlasses APK ({tag}, debug build)]({url})\n- **APK SHA-256:** `{digest}`",
    text,
)
if count != 1:
    sys.exit("Expected exactly one APK download block in README.md")
if updated != text:
    readme.write_text(updated, encoding="utf-8")
PY
    if ! git diff --quiet -- README.md; then
      git -c user.name='github-actions[bot]' \
        -c user.email='41898282+github-actions[bot]@users.noreply.github.com' \
        commit -m "docs: update APK download to $tag" \
        -m 'Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>' -- README.md
      git push origin HEAD:refs/heads/main
    fi
    ;;
  *) fail 'Expected plan, sign, publish, or readme' ;;
esac
