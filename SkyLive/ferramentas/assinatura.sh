#!/bin/bash
# Mantém a mesma assinatura em toda compilação; se ela mudar, o Android recusa atualizar o app por cima.
# O arquivo assinatura.enc fica no repositório, cifrado com o segredo DJI_APP_KEY. uso: assinatura.sh PASTA_DO_REPOSITORIO
enc="$1/assinatura.enc"; key="$HOME/.android/debug.keystore"; mkdir -p "$HOME/.android"
if [ -z "$DJI_APP_KEY" ]; then echo "Sem o segredo DJI_APP_KEY a assinatura não pode ser guardada"; exit 0; fi
cifra() { openssl enc -aes-256-cbc -pbkdf2 -iter 300000 -pass env:DJI_APP_KEY "$@"; }
if [ -f "$enc" ]; then
  # Parar é melhor do que gerar um APK que não instala por cima.
  cifra -d -in "$enc" -out "$key.novo" || { rm -f "$key.novo"; echo "::error::A assinatura guardada não abriu. O segredo DJI_APP_KEY mudou?"; exit 1; }
  mv "$key.novo" "$key"; echo "Assinatura recuperada do repositório"
else
  [ -f "$key" ] || keytool -genkeypair -keystore "$key" -storepass android -keypass android -alias androiddebugkey -dname "CN=Android Debug,O=Android,C=US" -keyalg RSA -keysize 2048 -validity 10950
  cifra -salt -in "$key" -out "$enc" || exit 1
  echo "Assinatura guardada no repositório"
fi
keytool -list -keystore "$key" -storepass android -alias androiddebugkey >/dev/null || { echo "::error::Assinatura inválida"; exit 1; }
