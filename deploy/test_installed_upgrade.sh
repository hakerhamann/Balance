#!/usr/bin/env bash
# Оба дерева должны быть собраны с -PbalanceDev=true и одинаковой тестовой подписью.
set -euo pipefail
serial=${1:?Укажите отдельный чистый эмулятор}
old=${2:?Укажите дерево 15ed3a7 или 69fd19b}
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
    version=24
    if [[ $root == "$old" ]]; then
        version=${3:?Укажите код старой сборки 22 или 23}
        [[ $version == 22 || $version == 23 ]]
    fi
    aapt dump badging "$root/$apk" | grep -F "package: name='ru.balance.dev' versionCode='$version'"
    aapt dump badging "$root/$tests" | grep -F "package: name='ru.balance.dev.test'"
done
install_pair() {
    for file in "$apk" "$tests"; do
        device install -r -t "$1/$file" | grep Success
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
device shell svc wifi disable
device shell svc data disable
device shell am force-stop ru.balance.dev
check_book check
device shell svc wifi enable
device shell svc data enable
device shell am force-stop ru.balance.dev
check_book check
