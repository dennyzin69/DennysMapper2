#!/bin/bash
# Pede blocos reais a cada servidor de mapa usado pelo app. uso: mapas.sh PASTA_DO_PROJETO SAIDA
src="$1/app/src/main/kotlin/br/com/dennysmapper/app/OfflineMaps.kt"; out=$2; mkdir -p "$out"
echo "## Servidores de mapa"; echo
for nome in SATELLITE TERRAIN; do
  url=$(sed -n "s/.*const val ${nome}_TILES = \"\(.*\)\".*/\1/p" "$src")
  for zyx in 10/557/375 14/8925/6010; do
    IFS=/ read -r z y x <<<"$zyx"; u=${url//\{z\}/$z}; u=${u//\{y\}/$y}; u=${u//\{x\}/$x}
    r=$(curl -sL -m 30 -o "$out/$nome-$z.jpg" -w '%{http_code} %{content_type} %{size_download}' "$u")
    case "$r" in "200 image/"*) echo "- ✅ $nome zoom $z: $r bytes";; *) echo "- ❌ $nome zoom $z: $r";; esac
  done
done
u=$(sed -n 's/.*const val STREETS_URL = "\(.*\)".*/\1/p' "$src")
r=$(curl -sL -m 30 -o /dev/null -w '%{http_code}' "$u"); [ "$r" = 200 ] && echo "- ✅ Ruas: $r" || echo "- ❌ Ruas: $r"
for u in $(sed -n 's/.*const val \(ROADS\|FONTS\)_URL = "\(.*\)".*/\2/p' "$src"); do
  u=${u//\{fontstack\}/Noto%20Sans%20Regular}; u=${u//\{range\}/0-255}
  r=$(curl -sL -m 30 -o "$out/hibrido.tmp" -w '%{http_code}' "$u"); [ "$r" = 200 ] && echo "- ✅ Híbrido ${u##*/}: $r" || echo "- ❌ Híbrido $u: $r"
  case "$u" in */planet) for l in transportation transportation_name place waterway water_name boundary; do grep -q "\"$l\"" "$out/hibrido.tmp" || echo "- ❌ Híbrido: falta a camada $l"; done;; esac
done; rm -f "$out/hibrido.tmp"
# Estudo: imagens públicas do INPE, de 2 m. Mede se o servidor aguenta entregar blocos direto ao app.
echo; echo "## INPE CBERS-4A, 2 m (estudo)"; echo
curl -sL -m 60 -w '%{http_code} em %{time_total}s' -o "$out/inpe.json" "https://data.inpe.br/bdc/stac/v1/search?collections=CB4A-WPM-PCA-FUSED-1&bbox=-39.0,-5.0,-38.9,-4.9&limit=20" | sed 's/^/- Busca: /'; echo
python3 -c '
import json,sys
fs=json.load(open(sys.argv[1]))["features"]; print(len(fs))
for f in fs: print(f["id"],f["properties"].get("eo:cloud_cover"),[(k,a["href"]) for k,a in f["assets"].items()])
' "$out/inpe.json" > "$out/inpe.txt" 2>&1
tif=$(grep -oE "https://[^' ]+\.tif" "$out/inpe.txt" | head -1)
if [ -n "$tif" ]; then for faixa in 0-65535 900000000-900400000 1500000000-1500400000; do curl -sL -m 60 -r $faixa -o /dev/null -w "- Faixa $faixa: %{http_code}, %{size_download} bytes em %{time_total}s\n" "$tif"; done; fi
exit 0
