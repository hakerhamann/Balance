#!/usr/bin/env bash
# Оба дерева должны быть собраны с -PbalanceDev=true и одинаковой тестовой подписью.
set -euo pipefail
serial=${1:?Укажите отдельный чистый эмулятор}
old=${2:?Укажите дерево v1.5.1}
[[ $serial =~ ^emulator-[0-9]+$ ]]
device() { adb -s "$serial" "$@"; }
[[ $(device shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]]
[[ $(device shell getprop sys.boot_completed | tr -d '\r') == 1 ]]
device shell dumpsys user | grep "State: RUNNING_UNLOCKED" >/dev/null || { echo "Дождитесь разблокировки тестового AVD"; exit 1; }
installed=$(device shell pm list packages ru.balance.dev)
[[ -z $installed ]]
apk=app/build/outputs/apk/debug/app-debug.apk
tests=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
fingerprint() { apksigner verify --print-certs "$1" | awk '/Signer #1 certificate SHA-256 digest/ {print $NF}'; }
cert=$(fingerprint "$old/$apk")
[[ -n $cert ]]
for root in "$old" .; do
    for file in "$apk" "$tests"; do
        [[ $(fingerprint "$root/$file") == "$cert" ]]
    done
    version=23
    if [[ $root == "$old" ]]; then version=22; fi
    aapt dump badging "$root/$apk" | grep -F "package: name='ru.balance.dev' versionCode='$version'"
    aapt dump badging "$root/$tests" | grep -F "package: name='ru.balance.dev.test'"
done
install_pair() {
    for file in "$apk" "$tests"; do
        device push -Z "$1/$file" /data/local/tmp/balance-test.apk
        device shell pm install -r -t /data/local/tmp/balance-test.apk | grep Success
    done
}
check_book() {
    device shell am instrument -w -e class ru.balance.InstalledUpgradeTest -e upgrade "$1" \
      ru.balance.dev.test/androidx.test.runner.AndroidJUnitRunner | tee -a /dev/stderr | grep 'OK (1 test)'
}
identity() { device shell dumpsys package ru.balance.dev | grep -E '^ +((userId|firstInstallTime)=)' ; }
install_pair "$old"
check_book seed
initial=$(identity)
[[ -n $initial ]]
install_pair .
[[ $(identity) == "$initial" ]]
check_book check
check_book check
