#!/bin/bash
# Guarda os arquivos de uma pasta no ramo "relatorio" do repositório, sem tocar no código.
# uso: relatorio.sh PASTA_ORIGEM NOME_DESTINO
set -e
src=$(realpath "${1:?}"); dest=${2:?}
work=$(mktemp -d)/rel
git config user.name "Dennys Mapper"; git config user.email "actions@users.noreply.github.com"
if git fetch -q origin relatorio 2>/dev/null; then git worktree add -q -B relatorio "$work" FETCH_HEAD
else git worktree add -q --orphan -b relatorio "$work"; fi
rm -rf "${work:?}/${dest:?}"; mkdir -p "$work/$dest"; cp -r "$src"/. "$work/$dest/"
# A chave da DJI nunca pode aparecer num relatório público.
if [ -n "$DJI_APP_KEY" ]; then grep -rlF -- "$DJI_APP_KEY" "$work/$dest" | while read -r f; do echo "Removido por conter a chave" > "$f"; done; fi
cd "$work"; git add -A; git commit -qm "Relatório: $dest" --allow-empty; git push -q origin relatorio
