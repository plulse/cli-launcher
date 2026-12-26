#!/bin/bash
# Starts a virtual phone with Android 17 at the Flip7's size, for phone/test.py. Made for GitHub's Linux machines.
set -eu
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm.rules >/dev/null
sudo udevadm control --reload-rules && sudo udevadm trigger --name-match=kvm
# Plain Android. The images with Google's apps crash while drawing the screen, over and over, on emulator 37.3.
IMAGE="system-images;android-37.2;default;x86_64"
SDK=$ANDROID_HOME/cmdline-tools/latest/bin
# The two tools below look in different places if they are not told.
export ANDROID_AVD_HOME=$HOME/.android/avd; mkdir -p "$ANDROID_AVD_HOME"
yes | "$SDK/sdkmanager" --licenses >/dev/null 2>&1 || true
"$SDK/sdkmanager" emulator platform-tools "$IMAGE" >/dev/null
echo no | "$SDK/avdmanager" create avd -n flip -k "$IMAGE" -d pixel_7 --force >/dev/null
CONFIG=$ANDROID_AVD_HOME/flip.avd/config.ini
sed -i -E '/^(hw\.lcd\.(width|height|density)|hw\.ramSize|hw\.keyboard|disk\.dataPartition\.size|vm\.heapSize) *=/d' "$CONFIG"
printf 'hw.lcd.width=1080\nhw.lcd.height=2520\nhw.lcd.density=420\nhw.ramSize=4096\nhw.keyboard=yes\ndisk.dataPartition.size=8G\nvm.heapSize=512\n' >> "$CONFIG"
nohup "$ANDROID_HOME/emulator/emulator" -avd flip -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics -memory 4096 -partition-size 8192 -gpu swiftshader_indirect > emulator.txt 2>&1 &
timeout 420 "$ANDROID_HOME/platform-tools/adb" wait-for-device shell 'until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 1; done' || { tail -40 emulator.txt; exit 1; }
echo "started after $SECONDS s"
# It says it is ready while it is still busy. Wait until the system has stayed up for a while.
A=$ANDROID_HOME/platform-tools/adb; P=; N=0; END=$((SECONDS + 240))
while [ $N -lt 10 ]; do
  Q=$(timeout 20 "$A" shell pidof system_server < /dev/null || true); M=$(timeout 20 "$A" shell pm path android < /dev/null 2>&1 || true)
  if [ -n "$Q" ] && [ "$P" = "$Q" ] && [[ $M == package:* ]]; then N=$((N + 1)); else N=0; echo "$SECONDS s: system is $Q, was $P. ${M:0:150}"; fi
  P=$Q
  if [ $SECONDS -gt $END ]; then
    echo "It doesn't settle."; tail -25 emulator.txt
    timeout 30 "$A" shell 'df -h /data; head -3 /proc/meminfo; uptime; logcat -b crash -d -t 80; logcat -b system -d | grep -iE "watchdog|lowmemory|died|FATAL" | tail -30' < /dev/null || true
    exit 1
  fi
  sleep 2
done
"$A" shell 'df -h /data | tail -1; grep MemAvailable /proc/meminfo; wm size; uptime' < /dev/null
