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
exit 0
