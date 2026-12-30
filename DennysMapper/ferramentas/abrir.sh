#!/bin/bash
# Abre o app num celular virtual, passa pelas telas e guarda fotos e erros. uso: abrir.sh APK SAIDA
apk=$1; out=$2; pkg=br.com.dennysmapper; mkdir -p "$out"
report="$out/resultado.md"; echo "## Teste de abertura" > "$report"; echo >> "$report"
alive() { [ -n "$(adb shell pidof $pkg | tr -d '\r')" ]; }
note() { if alive; then echo "- ✅ $1" >> "$report"; else echo "- ❌ $1: o app fechou" >> "$report"; fi; adb exec-out screencap -p > "$out/$2.png"; }
start() { adb shell am start -W -n $pkg/$pkg.app.MainActivity >/dev/null; }
tap() { # toca no elemento com o texto exato
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  pos=$(adb shell cat /sdcard/ui.xml | python3 -c '
import re,sys
m=re.search(r"text=\"%s\"[^>]*?bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\""%re.escape(sys.argv[1]),sys.stdin.read())
if m: a,b,c,d=map(int,m.groups()); print((a+c)//2,(b+d)//2)' "$1")
  if [ -n "$pos" ]; then adb shell input tap $pos; else echo "- ⚠️ não achei \"$1\" na tela" >> "$report"; fi
}
adb shell getprop ro.product.cpu.abilist > "$out/processador.txt"
adb install -g -r "$apk" > "$out/instalacao.txt" 2>&1 || { echo "- ❌ O APK não instalou neste celular virtual" >> "$report"; exit 0; }
adb logcat -c; start; sleep 25; note "Abertura" 1-inicio
i=2; for t in "Mapas" "Missões" "Voar" "Ajustes" "Início"; do alive || { start; sleep 10; }; tap "$t"; sleep 8; note "Tela $t" "$i-tela"; i=$((i+1)); done
adb shell am force-stop $pkg; sleep 2; start; sleep 12; note "Segunda abertura" "$i-reabertura"
adb logcat -d -b crash > "$out/falhas.txt"; adb logcat -d | grep -E "AndroidRuntime|dennysmapper|DEBUG  *:" | tail -400 > "$out/registro.txt"
adb shell run-as $pkg cat files/falha.txt > "$out/falha-app.txt" 2>/dev/null
exit 0
