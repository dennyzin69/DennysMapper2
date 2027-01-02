#!/bin/bash
# Abre o app num celular virtual, passa pelas telas e guarda fotos e erros. uso: abrir.sh APK SAIDA APK_DA_PROVA
apk=$1; out=$2; prova=$3; pkg=br.com.dennys.skylive; mkdir -p "$out"
report="$out/resultado.md"; echo "## Teste de abertura" > "$report"; echo >> "$report"
alive() { [ -n "$(adb shell pidof $pkg | tr -d '\r')" ]; }
note() { if alive; then echo "- ✅ $1" >> "$report"; else echo "- ❌ $1: o app fechou" >> "$report"; fi; adb exec-out screencap -p > "$out/$2.png"; }
start() { adb shell am start -W -n $pkg/$pkg.MainActivity >/dev/null; }
tap() { # toca no elemento com o texto exato
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  pos=$(adb shell cat /sdcard/ui.xml | python3 -c '
import re,sys
m=re.search(r"(?:text|content-desc)=\"%s\"[^>]*?bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\""%re.escape(sys.argv[1]),sys.stdin.read())
if m: a,b,c,d=map(int,m.groups()); print((a+c)//2,(b+d)//2)' "$1")
  if [ -n "$pos" ]; then adb shell input tap $pos; return 0; else return 1; fi
}
adb shell getprop ro.product.cpu.abilist > "$out/processador.txt"
adb install -g -r "$apk" > "$out/instalacao.txt" 2>&1 || { echo "- ❌ O APK não instalou neste celular virtual" >> "$report"; exit 0; }
adb logcat -c; start; sleep 25; note "Abertura" 1-inicio
# A biblioteca da DJI não roda neste processador; o app abre sem ela na segunda tentativa e as telas são testadas assim.
alive || { start; sleep 15; }
tap "Continuar" || tap "CONTINUAR" && { sleep 6; echo "- ⚠️ Aberto sem a SDK da DJI, incompatível com o celular virtual" >> "$report"; }
back() { adb shell input keyevent 4; sleep 2; }
# Passa por todas as telas como uma pessoa faria. uso: abre "botão" foto "nome da tela"
abre() { if tap "$1"; then sleep 3; note "$3" "$2"; else echo "- ❌ $3: o botão \"$1\" não apareceu" >> "$report"; adb exec-out screencap -p > "$out/$2.png"; fi; }
alive || { start; sleep 10; }
note "Início" 2-inicio
abre "Câmera e live" 3-voo "Tela de voo"
abre "Configuração" 4-live "Configuração da live"
abre "Câmera" 5-camera "Configuração da câmera"
abre "Vídeo" 6-video "Configuração do vídeo"
abre "Voo" 7-limites "Configuração do voo"
abre "Live" 8-live "Volta à aba da live"
abre "+ Adicionar destino" 9-destino "Novo destino"
abre "Twitch" 10-twitch "Destino da Twitch"
back; back; back
abre "Ajustes" 11-ajustes "Ajustes"
i=12
adb shell am force-stop $pkg; sleep 2; start; sleep 12; note "Segunda abertura" "$i-reabertura"
adb logcat -d -b crash > "$out/falhas.txt"; adb logcat -d | grep -E "AndroidRuntime|skylive|DEBUG  *:" | tail -400 > "$out/registro.txt"
adb shell run-as $pkg cat files/falha.txt > "$out/falha-app.txt" 2>/dev/null
adb shell run-as $pkg cat files/diario.txt > "$out/diario.txt" 2>/dev/null
# Live de verdade: o mesmo motor do app transmite por RTMP para um servidor neste computador, com uma imagem desenhada no lugar do drone.
adb shell am force-stop $pkg
ffmpeg -hide_banner -loglevel warning -y -listen 1 -i rtmp://0.0.0.0:1935/live/teste -c copy "$out/live.flv" > "$out/servidor.txt" 2>&1 &
servidor=$!; sleep 2
adb logcat -c; adb install -g -r "$prova" >> "$out/instalacao.txt" 2>&1; adb shell am start -W -n br.com.dennys.prova/.ProvaActivity > /dev/null; sleep 32
kill $servidor 2>/dev/null; wait $servidor 2>/dev/null
adb logcat -d | grep -E "PROVA|AndroidRuntime" | tail -60 > "$out/prova.txt"
ffprobe -v error -count_frames -show_entries stream=codec_name,profile,width,height,avg_frame_rate,sample_rate,nb_read_frames,duration -of compact "$out/live.flv" > "$out/recebido.txt" 2>&1
quadros=$(sed -n 's/.*codec_name=h264.*nb_read_frames=\([0-9]*\).*/\1/p' "$out/recebido.txt")
if [ "${quadros:-0}" -gt 200 ] && grep -q "codec_name=aac" "$out/recebido.txt"; then echo "- ✅ Live de teste: o servidor recebeu $quadros quadros de vídeo e o som" >> "$report"; else echo "- ❌ Live de teste: chegaram ${quadros:-0} quadros" >> "$report"; fi
ffmpeg -v error -y -sseof -3 -i "$out/live.flv" -frames:v 1 "$out/live.png" 2>> "$out/servidor.txt"
rm -f "$out/live.flv"
exit 0
