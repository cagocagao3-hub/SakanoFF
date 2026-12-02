# Sakano FF 4.1.0 — Clip Replay

Esta etapa troca o gravador tradicional pelo Clip Replay.

## Funcionamento

- Captura de tela com `MediaProjection`.
- Codificação H.264 por hardware com `MediaCodec`.
- Captura do áudio interno do Android em AAC (`AudioPlaybackCapture`).
- Buffer circular em memória, limitado a aproximadamente 14 MiB e cerca de 32 segundos.
- O MP4 só é criado quando o usuário toca na bolinha flutuante `30`.
- Clips salvos em `Movies/Sakano FF/Clips`.
- Perfil inicial: 720p, 30 FPS, bitrate de vídeo limitado a 2,8 Mbps.

## Permissões

1. Permissão de captura de tela do Android.
2. Permissão de áudio (`RECORD_AUDIO`) para Audio Playback Capture.
3. Permissão de exibição sobre outros apps para a bolinha flutuante.

Áudio interno exige Android 10 ou superior. Alguns jogos e aplicativos bloqueiam a captura de áudio por política própria; nesses casos, o vídeo pode ser salvo sem som ou a inicialização pode falhar.

## Observações técnicas

- Não há gravação MP4 contínua nem arquivo temporário de vídeo. Os pacotes H.264/AAC ficam em memória enquanto o Clipador está ativo.
- O primeiro Clip só fica disponível depois que o buffer acumula aproximadamente 30 segundos.
- O começo do arquivo é alinhado ao próximo keyframe disponível; a duração final pode variar ligeiramente em torno de 30 segundos.
- O consumo de desempenho depende do encoder de hardware, da resolução efetiva e do jogo. 720p/30 é o perfil inicial, não uma garantia de impacto zero.
- Esta fonte precisa ser compilada e testada em aparelho Android real antes de publicar como Release.

## Build

O workflow `.github/workflows/android.yml` compila e publica o APK assinado quando há push na branch `main`, desde que os quatro secrets de assinatura já estejam configurados:

- `SAKANO_KEYSTORE_BASE64`
- `SAKANO_STORE_PASSWORD`
- `SAKANO_KEY_ALIAS`
- `SAKANO_KEY_PASSWORD`
