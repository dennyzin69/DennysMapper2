# Arquitetura (versão 0.15.1)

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
O voo automático usa Virtual Stick, igual no Mini 3 e no Mini 4 Pro, em três camadas:

- `MissionPilot` (core/planner): lógica pura. Recebe posição e velocidade, devolve velocidade. Sobe, alinha, voa sempre de frente (gira parado no fim de cada linha), avança 6 m para conferir se o drone obedece na direção certa e só então voa a rota.
- `AutoFlight` (app): decolagem, tomada do comando, fotos, motivos de parada e retorno. Não depende do Android nem da SDK.
- `DjiLink` (drone/dji): só repassa os comandos à SDK.

Regra: na dúvida, para no ar e devolve o comando. Param a missão: manche mexido, botão de pausa, troca de modo, telemetria atrasada, posição congelada, poucos satélites, limites, desvio do comando, câmera recusando fotos e app fora da tela. Só bateria baixa e fim da missão mandam voltar para casa.

O andamento é salvo em `andamento.geojson` a cada foto. Ao mudar direção, altura ou contorno, `SurveyPlanner.plan` recebe as faixas prontas e planeja só o resto, com uma faixa de sobreposição.

Sem desvio de obstáculos. Se o app fechar no meio do voo, a expectativa é o drone ficar parado no ar, sem voltar sozinho (relato de outros projetos com Virtual Stick; falta confirmar neste aparelho): mude a chave de modo do controle para retomar.

O Mini 3 informa o dono do comando como UNKNOWN mesmo depois de entregá-lo (issue 829 da MSDK). Por isso vale `isVirtualStickEnable` com dono diferente de RC e OSDK, mais o modo de voo VIRTUAL_STICK quando informado.

## Situação

| Função | Situação | Onde |
|---|---|---|
| Desenho, edição, furos, desfazer, dados da área | Pronto | `PolygonEditor`, `MapsScreen` |
| KML, KMZ, SHP, GeoJSON, GPX | Pronto | `:core:gis-io` |
| Missão em grade, salvar, duplicar, exportar | Pronto | `SurveyPlanner`, `MissionsScreen` |
| Cobertura das fotos e falhas | Novo na 0.4.0 | `Coverage` |
| Autonomia e baterias | Novo na 0.4.0 | `Autonomy` |
| Tela horizontal com painéis que não cobrem o mapa | Refeito na 0.8.0 | `AppShell`, `FlyScreen`, `FlyHud` |
| Satélite, ruas, terreno, regiões offline, aviso de erro | Corrigido na 0.4.0 | `OfflineMaps`, `MapCanvas` |
| SDK da DJI: registro, telemetria, vídeo, câmera, gimbal, retorno | Escrito. **Falta testar com o Mini 3** | `:drone:dji` |
| Navegação assistida | Pronta, falta testar em campo | `RouteGuide` |
| Conferência da cobertura real, voo só das falhas | Novo na 0.10.0, testado só em simulação no computador | `Records`, `Coverage.compare` |
| Relatório PDF e cópia de segurança | Novo na 0.10.0, falta ver no aparelho | `Report`, `Backup` |
| Foco e nitidez das fotos, CSV, comparação, GeoTIFF, exportação em lote | Não iniciado | |
| Voo automático por Virtual Stick | Voou no Mini 3 na 0.5.2; o giro no fim da linha (0.6.0) só em simulação | `MissionPilot`, `AutoFlight` |
| Troca de bateria e replanejamento parcial | Pronto, testado só em simulação no computador | `Session`, `SurveyPlanner` |
| Pontos coletados com o drone, em pastas | Pastas novas na 0.11.0 | `Spot`, `PointsPanel`, `PointsScreen` |
| Início do voo arrastando o dedo | Novo na 0.11.0, falta ver no aparelho | `Launch` |
| Seguir os pontos coletados; limites gravados no drone | Novo na 0.15.0. **Falta testar com o Mini 3** | `SpotPilot`, `AutoFlight.follow`, `FlightLimits` |
| Decolar e pairar a 1,5 m | Novo na 0.14.0. **Falta testar com o Mini 3** | `AutoFlight.lift` |
| Galeria do cartão, pausa da gravação, pouso pelo H | Novo na 0.13.0. **Falta testar com o Mini 3** | `DjiGallery`, `GalleryScreen` |
| Clientes e propriedades (tela Mapas); bússola com horizonte | Novo na 0.13.0 | `Clients`, `ClientsScreen`, `FlightDial` |
| Registro de erros | Novo na 0.11.0 | `Journal`, `CrashLog` |
| Ajustes da câmera e calibração | Pronto, falta testar com o drone | `CameraSettings`, `DjiLink` |
| Avisos por voz | Pronto, falta ouvir no aparelho | `Announcer`, `Voice` |
| Botões do controle | Pronto; quais existem no RC-N1 precisa ser visto no aparelho | `ButtonGestures`, `RcPanel` |
| Mini 3 Pro e Mini 4 Pro, detectados sozinhos | Cálculo pronto, sem teste com o drone | `DroneModel` |
| Waypoints, órbita, fachada | Não iniciado | |

## App Key da DJI

1. Crie uma conta em https://developer.dji.com e um app do tipo Mobile SDK, Android, com o pacote `br.com.dennysmapper`.
2. Guarde a chave no segredo `DJI_APP_KEY` do repositório (Settings > Secrets and variables > Actions).
3. Gere o APK de novo. No primeiro uso o celular precisa de internet para registrar.

## Mapas

- Satélite: Sentinel-2 cloudless 2016 (camada `s2cloudless_3857`), EOX, CC BY 4.0. Resolução de 10 m.
- Híbrido: a mesma imagem (ou o HD, se houver chave) com ruas, rios, limites e nomes do OpenFreeMap (OpenStreetMap) em vetor. Uso comercial permitido, sem chave; até 3.000 blocos por download.
- De perto, o satélite e o híbrido usam o CBERS-4A WPM do INPE (2 m, CC BY 4.0), sem chave. `Cog` lê pedaços do GeoTIFF público, `InpeImagery` escolhe a cena mais limpa de cada região e monta os blocos, e `InpeTiles` os entrega ao MapLibre.
- Terreno: Terrain Light, EOX, com dados OpenStreetMap.
- Alta resolução: chave do MapTiler ou endereço próprio, em Ajustes. Só com internet, porque o download depende da licença.
- Ruas: OpenFreeMap, dados OpenStreetMap.
- Zonas de restrição aérea não são exibidas.
