#!/bin/bash
# Confere o APK gerado. uso: conferir.sh APK PASTA_DO_PROJETO
apk=$1; root=$2; ok=1
aapt=$(ls "$ANDROID_HOME"/build-tools/*/aapt2 | sort -V | tail -1)
info=$("$aapt" dump badging "$apk")
echo "## Conferência do APK"; echo
check() { if [ "$2" = "$3" ]; then echo "- ✅ $1: $2"; else echo "- ❌ $1: veio \"$2\", esperado \"$3\""; ok=0; fi; }
check "Pacote" "$(sed -n "s/^package: name='\([^']*\)'.*/\1/p" <<<"$info")" "br.com.dennysmapper"
want=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' "$root/app/build.gradle.kts")
check "Versão" "$(sed -n "s/^package:.*versionName='\([^']*\)'.*/\1/p" <<<"$info")" "$want"
names=$(sed -n "s/^application-label[^:]*:'\(.*\)'$/\1/p" <<<"$info" | sort -u)
check "Nome em todos os idiomas" "$names" "SkyMap $want"
check "Processador" "$(sed -n "s/^native-code: *//p" <<<"$info" | tr -d "'")" "arm64-v8a"
check "Biblioteca xCrash, exigida pela DJI" "$(unzip -p "$apk" "classes*.dex" | grep -ac "Lxcrash/ICrashCallback;" | awk '{print ($1>0)?"presente":"ausente"}')" "presente"
suites=$(find "$root" -path '*test-results*' -name '*.xml' -exec grep -ohE '<testsuite [^>]*' {} +)
total=$(grep -oE ' tests="[0-9]+"' <<<"$suites" | tr -dc '0-9\n' | awk '{s+=$1} END {print s+0}')
bad=$(grep -oE ' (failures|errors)="[0-9]+"' <<<"$suites" | tr -dc '0-9\n' | awk '{s+=$1} END {print s+0}')
check "Testes com falha (de $total)" "$bad" "0"
if [ -n "$DJI_APP_KEY" ]; then echo "- ✅ Chave da DJI: incluída"; else echo "- ⚠️ Chave da DJI: ainda não cadastrada. O app planeja, mas não conecta ao drone"; fi
# As rotinas do init rodam em paralelo: o que elas usam precisa existir antes, senão o app fecha ao abrir em alguns aparelhos.
late=$(awk '/^    init \{/{i=1} i && /^    (private )?(val|var) / && !/get\(\)/' "$root/app/src/main/kotlin/br/com/dennysmapper/app/AppViewModel.kt" | wc -l)
check "Variáveis criadas depois do início" "$((late))" "0"
signer=$(ls "$ANDROID_HOME"/build-tools/*/apksigner | sort -V | tail -1)
got=$("$signer" verify --print-certs "$apk" | sed -n "s/.*certificate SHA-256 digest: //p" | head -1)
want=$(keytool -list -v -keystore "$HOME/.android/debug.keystore" -storepass android -alias androiddebugkey 2>/dev/null | sed -n "s/.*SHA256: //p" | head -1 | tr -d ':' | tr 'A-F' 'a-f')
check "Assinatura fixa, para instalar por cima" "$got" "$want"
[ $ok = 1 ]
