# Zorak HQs

**Zorak HQs** é um aplicativo Android nativo (Kotlin + Jetpack Compose + Material 3) focado na leitura confortável de mangás, manhwas e HQs, com identidade visual marrom (*Espresso Escuro* e *Pergaminho Claro*), bloqueador de anúncios integrado, privacidade Zero-PII e atualizações remotas OTA.

---

## Principais Recursos

- **Biblioteca Completa:** visualização em grade (2, 3 ou 4 colunas) ou lista, badges de novos capítulos, filtros, ordenação, importação local de arquivos `.cbz`, `.zip` e pastas de imagens via Storage Access Framework (SAF) e **Migração de Fonte** preservando todo o progresso de leitura e marcadores.
- **Explorar e Busca Global Multi-Fontes:** navegação por populares, recentes e busca individual ou busca global paralela agrupada por fonte ativa, com diagnóstico integrado de conectividade e resolvedor WebView (Cloudflare).
- **Leitor Avançado:**
  - Modos **Paginado Horizontal (RTL/LTR)**, **Vertical Contínuo (Webtoon)** e **2 Páginas em Paisagem**.
  - **Auto-Split** automático de páginas duplas (`width > height`, respeitando RTL/LTR) e **Auto-Crop** de bordas em background com gerenciamento seguro de memória.
  - Pinch-to-zoom, double-tap, zonas de toque laterais, navegação pelos botões de volume, brilho independente, filtros de cor (**Normal**, **Sépia Marrom**, **Noturno**), grade de miniaturas, marcadores, salvar página na galeria (`MediaStore`) e compartilhar via `FileProvider`.
- **Atualizações em Segundo Plano e Downloads Offline:**
  - Verificação periódica via `WorkManager` (Manual, 3h, 6h, 12h ou 24h) com opção "Apenas Wi-Fi" e notificações agrupadas.
  - Fila persistida em Room com 1 a 5 downloads simultâneos (priorizar, pausar, retomar e remover), leitura 100% offline e **Limpeza Rápida com 1 Toque (One-Key Clean-Up)**.
- **Bloqueador de Anúncios Integrado:**
  - **DNS-over-HTTPS (DoH)** nativo com **AdGuard DNS** padrão (além de AdGuard Family, Cloudflare Security, DoH customizado e DNS do sistema).
  - Filtro local de hosts (`AdBlockEngine`) interceptando anúncios e trackers com HTTP `204` no `OkHttpClient` e na `WebView` interna, bloqueando pop-ups e redirecionamentos externos.
- **Auto-Atualização Unificada (OTA + APK):**
  - Consulta o manifesto oficial em [`update-manifest.json`](https://raw.githubusercontent.com/gabrielzxaa-bit/zorak-hqs/main/update-manifest.json) para atualizar conectores de fontes (`sources.json`), lista de bloqueio (`adblock-hosts.txt`), configuração do Ranking e novas versões do APK com verificação obrigatória de integridade **SHA-256**.
- **Controle de Conteúdo Adulto (+18) e Modo Discreto:**
  - Bloqueio `+18` ativo por padrão em catálogos, busca global, biblioteca, histórico, atualizações e `LibraryUpdateWorker` (sem apagar dados locais ao alternar).
  - Confirmação explícita de idade (**Age-Gate**) ao ativar e **Modo Discreto** opcional com desfoque/cobertura fosca em capas `+18` (compatível com Android 10+) e notificações mascaradas.
- **Ranking de Leitores (Diário, Semanal e Global):**
  - Ranking anônimo integrado à API Cloudflare Workers + D1, com validação anti-cheat de leitura orgânica (≥ 70% das páginas e ≥ 15s reais no leitor), pódio Top 3, Top 50, total de usuários ativos e edição rápida de apelido.

---

## Arquitetura e Stack Tecnológica

- **Linguagem & UI:** Kotlin, Jetpack Compose, Material 3 (single-activity, edge-to-edge com `WindowInsets`), Navigation Compose (rotas tipadas).
- **Padrão:** MVVM (`ViewModel` + `StateFlow`) com injeção manual limpa via `AppContainer`.
- **Persistência e Background:** Room Database (KSP), DataStore Preferences, WorkManager.
- **Rede e Parsing:** OkHttp3, `okhttp-dnsoverhttps`, Jsoup, Kotlinx Serialization JSON, Coil Compose, ZXing Core (QR Code Pix).
- **Motor Multi-Fontes Desacoplado:**
  - Telas e ViewModels comunicam-se exclusivamente com `MangaSource` e `SourceRegistry`.
  - **Camada Declarativa (`JsonConfigSource`):** conectores JSON (`MADARA_WP`, `MANGASTREAM`, `GENERIC_CSS`, `JSON_API`) gerenciados e atualizados via OTA pelo repositório oficial (`sources.json`).
  - **Camada Nativa (`ParsedHttpSource`):** conectores Kotlin dedicados para APIs complexas.
  - A interface do aplicativo mantém as fontes e o manifesto OTA travados no canal oficial do repositório, permitindo ao usuário ativar/desativar, reordenar, testar conectividade e resolver desafios Cloudflare via WebView.

---

## Privacidade Zero-Dados (Conformidade LGPD)

O **Zorak HQs** segue o princípio de **Privacidade por Padrão (Zero-PII)**:
- **Sem contas ou login proprietário.**
- **Zero coleta de dados pessoais:** nenhum SDK de analytics, telemetria, crash reporting com PII ou rastreamento publicitário.
- **Custódia exclusiva do usuário:** favoritos, progresso, histórico, marcadores e preferências ficam armazenados apenas no dispositivo, com suporte ao **Android Auto Backup** nativo (excluindo `downloads/` e `cache/`) e exportação/importação manual em `.zorak.json`.
- **Ranking Anônimo e Opcional (Opt-out):** quando o **Ranking de Leitores** está ativo, o aplicativo envia apenas um ID aleatório anônimo (UUIDv4), o apelido escolhido pelo usuário e hashes irreversíveis (**SHA-256**) de capítulos lidos organicamente — nunca títulos de obras, URLs em texto claro, capas, e-mail, `ANDROID_ID` ou qualquer dado pessoal. Pode ser desativado a qualquer momento em *Configurações → Ranking de Leitores*.

---

## Aviso Legal e Direitos Autorais

- O **Zorak HQs** é um projeto independente e estritamente **sem fins lucrativos**.
- O aplicativo atua **apenas como cliente/agregador independente para fontes externas pré-configuradas**, não criando, traduzindo, modificando, hospedando nem distribuindo obras, mangás, HQs, capítulos ou imagens em servidores próprios.
- Todo conteúdo exibido pertence integralmente aos seus respectivos **autores, editores e proprietários dos sites de origem**.
- Apoie sempre os criadores adquirindo lançamentos oficiais. Eventuais solicitações de remoção de conteúdo (DMCA / direitos autorais) devem ser encaminhadas diretamente aos administradores dos respectivos sites de origem.

---

## Apoio Voluntário via Pix

O **Zorak HQs** é gratuito e sem fins lucrativos. Caso deseje apoiar o desenvolvedor na manutenção técnica do aplicativo, há uma opção de **doação estritamente voluntária via Pix** diretamente na tela *Configurações → Apoiar o Zorak HQs* (com QR Code dinâmico e código EMV Pix Copia e Cola com CRC16-CCITT).

> Doações via Pix não constituem venda, assinatura, pagamento por acesso a obras nem concedem privilégios sobre conteúdos de terceiros.

---

## Compilação Local e Releases na Nuvem

### Pré-requisitos
- JDK 21
- Android SDK (compileSdk 36.1 / targetSdk 36 / minSdk 24)

### Build e Testes Locais
```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

### Publicação de Novas Versões (GitHub Actions)
Consulte [README_UPDATE.md](README_UPDATE.md) para gerar a keystore persistente (`zorak-release.jks`), configurar os secrets no repositório `gabrielzxaa-bit/zorak-hqs` e disparar builds assinados automaticamente na nuvem com atualização do `update-manifest.json`.
