#!/usr/bin/env bash
# Kjører iOS-appen i simulatoren mot en falsk antenne. simulator.sh <telefon|nettbrett> <enhet>
# Med bare <enhet> startes simulatoren, og id-en skrives ut.
set -u
device=${*: -1}; size=$1
udid=$(xcrun simctl list devices available -j | python3 -c '
import json,sys
d=json.load(sys.stdin)["devices"]
print([x["udid"] for k in sorted(d) if "iOS" in k for x in d[k] if x["name"]==sys.argv[1]][-1])' "$device") || exit 1
xcrun simctl bootstatus "$udid" -b >/dev/null
[ $# = 1 ] && { echo "$udid"; exit; }
xcrun simctl spawn "$udid" defaults write com.apple.keyboard.preferences DidShowContinuousPathIntroduction -bool true
xcrun simctl location "$udid" set 59.91,10.75
export TEST_RUNNER_SHOTS="$PWD/bilder/$size"; mkdir -p "$TEST_RUNNER_SHOTS"
xcodebuild test -only-testing:UITests/AppTests/testByttA -only-testing:UITests/AppTests/testByttB -only-testing:UITests/AppTests/testByttC -only-testing:UITests/AppTests/testByttD -only-testing:UITests/AppTests/testByttE -only-testing:UITests/AppTests/testByttF -only-testing:UITests/AppTests/testByttG -only-testing:UITests/AppTests/testByttH -project ios/xcode/Oversight.xcodeproj -scheme Oversight -destination "id=$udid" \
  -derivedDataPath build/xcode -parallel-testing-enabled NO -test-timeouts-enabled YES -maximum-test-execution-time-allowance 600 -default-test-execution-time-allowance 600 2>&1 |
  tee xcode.log | grep --line-buffered -E "Test Case .*(started|passed|failed)|exceeded|BUILD|TEST BUILD|^BYTT|^TRE"
code=${PIPESTATUS[0]}
grep -E "error:|Test Case .*(passed|failed)|^e: |BUILD|TEST (SUCC|FAIL)|warning: .*Oversight" xcode.log | awk '!x[$0]++' | cut -c1-7000 | head -80
[ $code = 0 ] || { tail -40 xcode.log | cut -c1-1000; xcrun simctl spawn "$udid" log show --last 15m --predicate 'process == "Oversight" AND messageType >= 16' 2>/dev/null | tail -30 | cut -c1-600; }
for f in "$TEST_RUNNER_SHOTS"/*.png; do
  [ -e "$f" ] || continue
  sips -Z 1400 -s format jpeg -s formatOptions 75 "$f" --out "$f.jpg" >/dev/null
  echo "::group::Skjermbilde $(basename "$f" .png)"; base64 -i "$f.jpg" | tr -d '\n'; echo; echo "::endgroup::"
  rm "$f.jpg"
done
exit $code
