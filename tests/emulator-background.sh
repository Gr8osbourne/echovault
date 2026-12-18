#!/bin/bash
# With EchoVault closed: record as the icon does, and see the page take the recording in with nothing
# on screen; then the same with no internet, which waits for the job. Run by the Android workflow.
set -u
APK=$1
P=my.echovault.recorder
fail() {
  echo "::error::$1"
  adb logcat -d | grep -iE "echovault|AndroidRuntime|chromium|ForegroundService|JobScheduler.*echovault" | tail -80
  adb shell dumpsys jobscheduler $P | grep -A25 "echovault" | head -60
  exit 1
}
inbox() { adb shell "ls /data/data/$P/files/inbox 2>/dev/null" | tr -d '\r'; }
log() { adb logcat -d -s EchoVaultWork:I EchoVaultRecorder:W | tr -d '\r'; }
wait_log() { for _ in $(seq 1 "$2"); do log | grep -q "$1" && return 0; sleep 2; done; return 1; }
record() {
  adb shell am start-foreground-service -n $P/.RecorderService -a $P.action.START
  sleep 5
  adb shell am start-foreground-service -n $P/.RecorderService -a $P.action.STOP
}

adb root; adb wait-for-device; sleep 3
adb install -r "$APK" || fail "could not install"
adb shell pm grant $P android.permission.RECORD_AUDIO
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
# Once open and closed again, so it isn't in the "never opened" state.
adb shell am start -W -n $P/.MainActivity; sleep 12
adb shell input keyevent HOME; sleep 1
adb shell am kill $P; sleep 1; adb shell am force-stop $P; sleep 2
adb shell pidof $P && fail "the app is still running"

adb logcat -c
echo "--- online, app closed"
record
sleep 2; echo "inbox: $(inbox)"
wait_log "finished: .*with no window" 45 || fail "the page never finished with the app closed"
log
log | grep -q "finished: app, with no window" || fail "expected 'app' (no Gemini key on this phone)"
[ -z "$(inbox)" ] || fail "the recording was not taken in"
sleep 3
adb shell dumpsys activity services $P | grep -q "isForeground=true" && fail "the service is still in the foreground"
adb shell dumpsys notification --noredact | grep -q "Open EchoVault to write it out" || fail "the notification was not updated"

echo "--- offline, then online"
adb shell am force-stop $P; adb logcat -c
adb shell svc wifi disable; adb shell svc data disable; sleep 6
record
sleep 4
echo "inbox: $(inbox)"
[ -n "$(inbox)" ] || fail "offline: the recording should wait"
adb shell dumpsys notification --noredact | grep -q "back online" || fail "offline: the notification should say it waits"
adb shell dumpsys jobscheduler | grep -q "WriteOutJob" || fail "no job is waiting for the internet"
adb shell svc wifi enable; adb shell svc data enable
wait_log "finished: .*with no window" 90 || fail "the job did not run once back online"
log
[ -z "$(inbox)" ] || fail "the offline recording was not taken in"

echo "--- opening the app while it works"
adb shell am force-stop $P; adb logcat -c
record
adb shell am start -n $P/.MainActivity
wait_log "finished: .*in the app's window" 60 || fail "the app's window did not take over"
log
adb logcat -d | grep -A12 "FATAL EXCEPTION" | grep -q "$P" && fail "the app crashed"
echo "all emulator checks passed"
