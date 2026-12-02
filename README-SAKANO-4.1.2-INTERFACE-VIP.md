# Sakano FF 4.1.2 — Interface simplificada e VIP (pré-lançamento)

## Interface
- Tela inicial simplificada, com estado do Clip Replay, ação principal e dois indicadores.
- Tipografia Android sans-serif consistente e números tabulares para melhorar alinhamento.
- Botões mais compactos, cartões com menos elementos e navegação com página VIP.
- Mantém biblioteca, ajustes, atualizações e captura Clip Replay da versão anterior.

## VIP nesta versão
- Nova tela informativa Sakano VIP.
- Qualidade de bitrate alta aparece como recurso VIP; a qualidade equilibrada continua gratuita.
- O estado `vip_verified` é reservado para uma futura validação segura de compra.
- **A cobrança real ainda NÃO está ativada.** O botão informa isso e não solicita dinheiro.

## O que falta para vender VIP de verdade
1. Criar o produto/assinatura no Google Play Console e definir preço/regiões.
2. Integrar Google Play Billing Library e consultar os produtos pelo ID real.
3. Validar compras no servidor usando Google Play Developer API; nunca confiar apenas em SharedPreferences.
4. Implementar restauração de compras, cancelamento/expiração e suporte.
5. Publicar em canal de teste da Play Store e validar o fluxo antes de cobrar usuários.

Não habilitar `vip_verified` manualmente em produção. O acesso pago deve vir de uma compra validada no servidor.

## Build
- `versionCode`: 50
- `versionName`: 4.1.2
- Package: `com.sakano.ff`
- Este pacote contém código-fonte. A compilação e os testes em aparelho Android ainda são necessários.
