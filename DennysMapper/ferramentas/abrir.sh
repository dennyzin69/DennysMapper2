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
# Percorre o app como uma pessoa faria: Início, planos, desenho, câmera e ajustes. uso: passeio PREFIXO ROTULO
passeio() {
  p=$1; r=$2; alive || { start; sleep 10; }
  note "$r: Início" "${p}1-inicio"
  if tap "Câmera"; then sleep 8; note "$r: Câmera" "${p}4-camera"; tap "Configuração"; sleep 2; tap "Voo"; sleep 3; note "$r: Configuração de voo" "${p}8-config"; tap "Missão"; sleep 3; note "$r: Missão" "${p}12-missao"; tap "Missão"; sleep 1; tap "Modo de visualização"; sleep 2; tap "Mapa"; sleep 6; note "$r: Voo no mapa" "${p}5-voo"
    if tap "Áreas"; then sleep 2; note "$r: Áreas" "${p}9-areas"
      if tap "Criar mapa"; then sleep 9; note "$r: Criar mapa" "${p}3-criar"; tap "Cancelar"; sleep 1; back; else echo "- ❌ $r: Criar mapa não abriu" >> "$report"; fi
    else echo "- ❌ $r: Áreas não abriu" >> "$report"; fi
    if tap "Pontos"; then sleep 2; note "$r: Pontos" "${p}7-pontos"; else echo "- ❌ $r: Pontos não abriu" >> "$report"; fi
    back
  else echo "- ❌ $r: Câmera não abriu" >> "$report"; fi
  if tap "Mapas"; then sleep 3; note "$r: Mapas" "${p}10-clientes"; tap "Novo cliente"; sleep 3; note "$r: Novo cliente" "${p}11-cliente"; back; back; else echo "- ❌ $r: Mapas não abriu" >> "$report"; fi
  if tap "Ajustes"; then sleep 4; note "$r: Ajustes" "${p}6-ajustes"; back; else echo "- ❌ $r: Ajustes não abriu" >> "$report"; fi
}
# O app só trabalha na horizontal.
passeio h "Horizontal"; i=7
adb shell am force-stop $pkg; sleep 2; start; sleep 12; note "Segunda abertura" "$i-reabertura"
adb logcat -d -b crash > "$out/falhas.txt"; adb logcat -d | grep -E "AndroidRuntime|dennysmapper|DEBUG  *:" | tail -400 > "$out/registro.txt"
adb shell run-as $pkg cat files/falha.txt > "$out/falha-app.txt" 2>/dev/null
adb shell run-as $pkg cat files/diario.txt > "$out/diario.txt" 2>/dev/null
exit 0
