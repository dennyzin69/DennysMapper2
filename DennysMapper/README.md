# Dennys Mapper

Planejamento de mapeamento aéreo para Android, offline, com foco agrícola. Versão 0.3.0.

> A integração DJI usa a SDK oficial e exige uma App Key (ver `docs/ARQUITETURA.md`). Ela ainda não foi testada com o drone real.

## Gerar o APK

**Android Studio** (computador): abra a pasta, espere sincronizar e use *Build > Build APK(s)*.

**GitHub** (sem instalar nada): envie o projeto para um repositório. A ação "APK de teste" roda os testes
e deixa o arquivo `dennys-mapper-debug` na aba *Actions*.

**Linha de comando** (JDK 17 e Android SDK 35): `./gradlew test :app:assembleDebug`

Release: crie `keystore.properties` (campos em `app/build.gradle.kts`) e rode `./gradlew :app:assembleRelease`.
Sem ele, o APK de release sai sem assinatura e não instala.

## Usar

1. **Mapas**: desenhe a área no satélite ou importe KML, KMZ, GeoJSON ou Shapefile em `.zip`. Baixe a região para usar offline.
2. **Missões**: ajuste altura, sobreposição e direção das linhas. Salve e exporte.
3. **Voar**: câmera, mapa, telemetria e navegação assistida. Você pilota.

## Documentação

- `docs/ANALISE_TECNICA.md`: compatibilidade do Mini 3, riscos e plano.
- `docs/ARQUITETURA.md`: módulos, regras e situação de cada etapa.
