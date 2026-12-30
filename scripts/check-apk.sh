#!/bin/sh
# Checks what README.md promises: the APK asks for the listed permissions only.
# Usage: scripts/check-apk.sh <apk>, with ANDROID_HOME set.
set -eu

apk=$1
aapt2=$(printf '%s\n' "$ANDROID_HOME"/build-tools/*/aapt2 | sort -V | tail -n 1)

expected="android.permission.ACCESS_NETWORK_STATE
android.permission.INTERNET
android.permission.RECEIVE_BOOT_COMPLETED
android.permission.health.READ_ACTIVE_CALORIES_BURNED
android.permission.health.READ_BLOOD_PRESSURE
android.permission.health.READ_BODY_FAT
android.permission.health.READ_DISTANCE
android.permission.health.READ_ELEVATION_GAINED
android.permission.health.READ_EXERCISE
android.permission.health.READ_HEALTH_DATA_HISTORY
android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND
android.permission.health.READ_HEART_RATE
android.permission.health.READ_HEART_RATE_VARIABILITY
android.permission.health.READ_MINDFULNESS
android.permission.health.READ_OXYGEN_SATURATION
android.permission.health.READ_POWER
android.permission.health.READ_RESPIRATORY_RATE
android.permission.health.READ_RESTING_HEART_RATE
android.permission.health.READ_SKIN_TEMPERATURE
android.permission.health.READ_SLEEP
android.permission.health.READ_SPEED
android.permission.health.READ_STEPS
android.permission.health.READ_TOTAL_CALORIES_BURNED
android.permission.health.READ_VO2_MAX
android.permission.health.READ_WEIGHT
com.health.openscale.READ_WRITE_DATA"
# AndroidX adds a permission that only the app itself can hold.
actual=$("$aapt2" dump permissions "$apk" | sed -n "s/^uses-permission.*name='\([^']*\)'.*/\1/p" |
    grep -v 'DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION$' | LC_ALL=C sort)
if [ "$actual" != "$expected" ]; then
    printf 'Unexpected permissions in %s:\n%s\n' "$apk" "$actual" >&2
    exit 1
fi

echo "$apk: only the listed permissions"
