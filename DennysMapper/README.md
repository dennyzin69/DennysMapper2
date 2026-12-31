# SkyMap

Planejamento de mapeamento aéreo para Android, offline, com foco agrícola. Versão 0.7.2.

> A integração DJI usa a SDK oficial e exige uma App Key (ver `docs/ARQUITETURA.md`). Conexão, vídeo e voo manual já funcionaram no Mini 3 com RC-N1. O voo automático já voou no Mini 3 (0.5.2).

## Gerar o APK

**Android Studio** (computador): abra a pasta, espere sincronizar e use *Build > Build APK(s)*.

**GitHub** (sem instalar nada): envie o projeto para um repositório. A ação "APK de teste" roda os testes
e deixa o arquivo `dennys-mapper-debug` na aba *Actions*.

**Linha de comando** (JDK 17 e Android SDK 35): `./gradlew test :app:assembleDebug`

Release: crie `keystore.properties` (campos em `app/build.gradle.kts`) e rode `./gradlew :app:assembleRelease`.
Sem ele, o APK de release sai sem assinatura e não instala.

## Usar

O app abre no Início, com três opções:

1. **Planos de voo**: *Criar voo* abre o mapa para desenhar o talhão (ou importar KML, KMZ, GeoJSON e Shapefile em `.zip`). Os talhões ficam separados por cliente e fazenda. No plano, ajuste drone, altura, sobreposição e direção.
2. **Câmera**: imagem, mapa, telemetria, bússola e voo automático, com pausa, continuação após troca de bateria e mudança de direção do que falta.
3. **Ajustes**: conexão, calibração da bússola e da IMU, sons e voz, limites, satélite HD e simulador do drone.
4. **Pontos coletados**: marcados com o drone, pelo menu inicial ou pela tela Câmera; viram talhão ou arquivo KML, Shapefile, KMZ, GeoJSON ou GPX.

## Documentação

- `docs/ANALISE_TECNICA.md`: compatibilidade do Mini 3, riscos e plano.
- `docs/ARQUITETURA.md`: módulos, regras e situação de cada etapa.
