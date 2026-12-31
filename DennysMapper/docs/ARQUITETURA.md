# Arquitetura (versão 0.4.1)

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

| Função | Situação | Onde |
|---|---|---|
| Desenho, edição, furos, desfazer, dados da área | Pronto | `PolygonEditor`, `MapsScreen` |
| KML, KMZ, SHP, GeoJSON, GPX | Pronto | `:core:gis-io` |
| Missão em grade, salvar, duplicar, exportar | Pronto | `SurveyPlanner`, `MissionsScreen` |
| Cobertura das fotos e falhas | Novo na 0.4.0 | `Coverage` |
| Autonomia e baterias | Novo na 0.4.0 | `Autonomy` |
| Tela horizontal com painéis que não cobrem o mapa | Refeito na 0.4.0 | `AppShell`, `FlyScreen` |
| Satélite, ruas, terreno, regiões offline, aviso de erro | Corrigido na 0.4.0 | `OfflineMaps`, `MapCanvas` |
| SDK da DJI: registro, telemetria, vídeo, câmera, gimbal, retorno | Escrito. **Falta testar com o Mini 3** | `:drone:dji` |
| Navegação assistida | Pronta, falta testar em campo | `RouteGuide` |
| Qualidade das fotos, registro por foto (CSV) | Não iniciado | |
| Recuperação de missão, relatório PDF | Não iniciado | |
| Comparação e GeoTIFF, backup, exportação em lote | Não iniciado | |
| Waypoints, órbita, fachada, Virtual Stick | Não iniciado | |

## App Key da DJI

1. Crie uma conta em https://developer.dji.com e um app do tipo Mobile SDK, Android, com o pacote `br.com.dennysmapper`.
2. Guarde a chave no segredo `DJI_APP_KEY` do repositório (Settings > Secrets and variables > Actions).
3. Gere o APK de novo. No primeiro uso o celular precisa de internet para registrar.

## Mapas

- Satélite: Sentinel-2 cloudless 2016 (camada `s2cloudless_3857`), EOX, CC BY 4.0. Resolução de 10 m.
- Terreno: Terrain Light, EOX, com dados OpenStreetMap.
- Alta resolução: chave do MapTiler ou endereço próprio, em Ajustes. Só com internet, porque o download depende da licença.
- Ruas: OpenFreeMap, dados OpenStreetMap.
- Zonas de restrição aérea não são exibidas.
