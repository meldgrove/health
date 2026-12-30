#!/bin/sh
# Checks what README.md promises: the APK asks for the listed permissions only,
# above all not for internet access.
# Usage: scripts/check-apk.sh <apk>, with ANDROID_HOME set.
set -eu

apk=$1
aapt2=$(printf '%s\n' "$ANDROID_HOME"/build-tools/*/aapt2 | sort -V | tail -n 1)

expected="android.permission.health.READ_BODY_FAT
android.permission.health.READ_EXERCISE
android.permission.health.READ_HEALTH_DATA_HISTORY
android.permission.health.READ_HEART_RATE
android.permission.health.READ_HEART_RATE_VARIABILITY
android.permission.health.READ_RESTING_HEART_RATE
android.permission.health.READ_SLEEP
android.permission.health.READ_STEPS
android.permission.health.READ_WEIGHT
com.health.openscale.READ_WRITE_DATA"
# AndroidX adds a permission that only the app itself can hold.
actual=$("$aapt2" dump permissions "$apk" | sed -n "s/^uses-permission.*name='\([^']*\)'.*/\1/p" |
    grep -v 'DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION$' | sort)
if [ "$actual" != "$expected" ]; then
    printf 'Unexpected permissions in %s:\n%s\n' "$apk" "$actual" >&2
    exit 1
fi

echo "$apk: no internet access"
