# Análise técnica

Consulta em 29/12/2026. Versão atual do SDK: DJI Mobile SDK (MSDK) V5 5.21.0.

## 1. DJI Mini 3

| Função | Situação | Base |
|---|---|---|
| Controle RC-N1 + celular Android | Suportado | Lista da DJI: aeronave 01.00.05.00, RC-N1 04.16.05.00 |
| Controle DJI RC (com tela) | **Fora da lista** | A DJI diz que combinações não listadas não são suportadas |
| Missão Waypoint nativa | **Não existe** | FAQ e suporte da DJI |
| Virtual Stick | Suportado | Suporte da DJI; comandos entre 5 e 25 Hz |
| Posição, altitude, modo de voo | Suportado | Suporte da DJI |
| Bateria, satélites, conexão, câmera, RTH, simulador | A confirmar no aparelho | Interfaces existem no MSDK; falta validar neste modelo |
| Foto temporizada | 2 s em JPEG, 5 s em JPEG+RAW, 12 MP | Especificação da DJI |

**Consequência:** a rota automática é possível, mas quem voa é o celular, que envia comandos de velocidade
várias vezes por segundo. Se o app travar ou o enlace cair, a missão para. Isso é diferente de um drone com
Waypoint nativo, que guarda a missão a bordo.

## 2. Riscos

| Risco | Tratamento |
|---|---|
| Perda de enlace ou travamento em voo | Testar o comportamento real no simulador e em voo baixo antes de liberar; watchdog; RTH configurado antes da decolagem |
| Celular suspende o app | Serviço em primeiro plano, tela ligada e aviso de economia de bateria |
| Mini 3 sem sensor de obstáculo frontal | Altura mínima com folga sobre árvores, torres e fios; confirmação do piloto |
| Relevo | A altura é relativa à decolagem. Seguir o terreno exige modelo de elevação offline (evolução futura) |
| GNSS sem RTK | Precisão de metros: sem pontos de controle, o ortomosaico serve para visualizar e medir, não para georreferenciamento de imóvel |
| Obturador eletrônico | Pode distorcer em velocidade alta; limitar a velocidade |
| SDK pode mudar ou deixar de aceitar o modelo | SDK isolado em `:drone:dji`; o resto do app não depende dele |
| Mapas offline | Google e Esri não permitem baixar livremente. Usar fonte cuja licença permita, ou MBTiles/ortomosaico do próprio usuário |
| Espaço aéreo | O app não substitui a consulta ao DECEA/SARPAS nem traz zonas atualizadas |

## 3. Decisões

- **Núcleo em Kotlin puro**, sem Android: geometria, planejador, GIS e segurança são testados fora do aparelho.
- **Leitor de Shapefile próprio**: evita GDAL/GeoTools, pesados ou problemáticos no Android.
- **Datum antigo é recusado** (SAD69, Córrego Alegre): aceitar sem transformar deslocaria o talhão dezenas de metros.
- **Margem calculada de forma exata**, sem encolher o polígono: rota correta em talhões recortados e com furos.
- **Dado de telemetria ausente bloqueia** o início da missão.

## 4. Plano para o voo automático (Etapa 9)

1. Registrar o app na DJI (App Key vinculada a `br.com.dennysmapper`) e ler telemetria, sem comandar.
2. Navegação assistida: rota, desvio lateral e fotos na tela; o piloto voa. É também a alternativa se o passo 3 não for seguro.
3. Virtual Stick no simulador, com perda de enlace, bateria baixa e retomada de controle pelo piloto.
4. Voo real baixo, em área aberta, com o piloto pronto para assumir. Só então uma missão completa.

## Fontes

- https://developer.dji.com/doc/mobile-sdk-tutorial/en/ (versões e firmwares)
- https://github.com/dji-sdk/Mobile-SDK-Android-V5/issues/654 (combinações aceitas)
- https://sdk-forum.dji.net/hc/en-us/articles/19091696603289-Do-DJI-MINI-3-and-DJI-MINI-3-PRO-support-airline-flight- (sem Waypoint)
- https://sdk-forum.dji.net/hc/en-us/community/posts/19983120681113-Mini-3-and-Mini-3-Pro-MSDK-Support (Virtual Stick)
- https://sdk-forum.dji.net/hc/en-us/community/posts/30560252989593/comments/30659468801945 (5 a 25 Hz)
- https://www.dji.com/ph/support/product/mini-3 (câmera)
