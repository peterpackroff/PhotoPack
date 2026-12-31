#!/usr/bin/env bash
# Signs the widgets inside an ad hoc signed .xcarchive again, with the Keychain group of the app.
#
#   sign-widgets.sh <path to PhotoPack.xcarchive> <team id>
#
# The widgets read the login that the app keeps in the Keychain, and their signature must say so, or the export would
# leave it out. The group begins with the team id, which only the upload job knows. The export then signs for real and
# keeps what the signatures ask for.
#
# Environment: CODESIGN is the codesign command (default: codesign).
set -euo pipefail
export LC_ALL=C

archive=${1:?usage: sign-widgets.sh <xcarchive> <team id>}
team=${2:?usage: sign-widgets.sh <xcarchive> <team id>}
codesign_cmd=${CODESIGN:-codesign}
template="$(cd "$(dirname "$0")/../.." && pwd)/app/iosApp/PhotoPackWidgets/PhotoPackWidgets.entitlements"

fail() {
  echo "::error title=Widget signing::$*" >&2
  exit 1
}

app="$archive/Products/Applications/PhotoPack.app"
widgets="$app/PlugIns/PhotoPackWidgets.appex"
[ -d "$widgets" ] || fail "The widgets are not inside the app: $widgets is missing."
[ -f "$template" ] || fail "The entitlements file $template does not exist."

entitlements=$(mktemp)
trap 'rm -f "$entitlements"' EXIT
sed "s/\$(AppIdentifierPrefix)/$team./" "$template" > "$entitlements"

"$codesign_cmd" --force --sign - --timestamp=none --entitlements "$entitlements" "$widgets" || fail "codesign could not sign the widgets"
# The signature of the app covers the widgets, so it is made again; what the app asks for stays.
"$codesign_cmd" --force --sign - --timestamp=none --preserve-metadata=entitlements "$app" || fail "codesign could not sign the app"
"$codesign_cmd" --verify --deep --strict "$app" || fail "The signature of the app does not verify."
echo "The widgets are signed with the Keychain group of the app."
