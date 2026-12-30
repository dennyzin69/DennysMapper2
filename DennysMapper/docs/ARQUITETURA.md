# Arquitetura (versão 0.3.0)

```
:app ─┬─ :core:planner ─── :core:geo
      ├─ :core:gis-io ──── :core:geo
      └─ :drone:dji ────── :core:drone-api
```

| Módulo | Conteúdo |
|---|---|
| `:core:geo` | Coordenadas, UTM/SIRGAS 2000, medidas, editor de polígonos |
| `:core:planner` | Fotogrametria, linhas de voo, guia de rota |
| `:core:gis-io` | KML, KMZ, SHP (zip), GeoJSON, GPX |
| `:core:drone-api` | `DroneLink` (contrato com o fabricante), estado do drone, regras de segurança |
| `:drone:dji` | Único módulo que conhece o DJI Mobile SDK V5 (5.21.0) |
| `:app` | Telas em Compose, mapa MapLibre, gravação local |

Regras: `:core:*` nunca importa Android nem DJI. Dado não recebido fica nulo e aparece como "—".
O app não envia comandos de Virtual Stick. O único comando de voo é o retorno para casa, com confirmação.

## Situação

| Função | Situação |
|---|---|
| Registro da SDK, USB, telemetria, vídeo, foto, gravação, gimbal, retorno | Escrito com as interfaces oficiais. **Falta testar com o Mini 3** |
| Disparo por intervalo | Escrito. Confirmar no Mini 3 se 255 significa contínuo |
| Desenho, edição, furos, desfazer, dados da área | Pronto |
| Mapa de satélite (10 m), ruas, fonte própria, regiões offline | Pronto, falta testar em campo |
| Missão em grade, girar linhas, salvar, duplicar, exportar | Pronto |
| Navegação assistida com alertas | Pronta, falta testar em campo |
| Exposição, ISO, obturador | Não iniciado |
| Waypoints manuais, órbita, inspeção, fachada | Não iniciado |
| Registro de voo, vínculo de fotos com GPS | Não iniciado (o trajeto aparece no mapa, mas não é salvo) |
| Medição avulsa, terreno, modo demonstração | Não iniciado |
| Virtual Stick | Não iniciado. Só depois de validar telemetria e perda de sinal no aparelho |

## App Key da DJI

1. Crie uma conta em https://developer.dji.com e um app do tipo Mobile SDK, Android, com o pacote `br.com.dennysmapper`.
2. Guarde a chave no segredo `DJI_APP_KEY` do repositório (Settings > Secrets and variables > Actions).
3. Gere o APK de novo. No primeiro uso o celular precisa de internet para registrar.

## Mapas

- Satélite: Sentinel-2 cloudless 2016, EOX, CC BY 4.0. Resolução de 10 m.
- Ruas: OpenFreeMap, dados OpenStreetMap.
- Zonas de restrição aérea não são exibidas.
