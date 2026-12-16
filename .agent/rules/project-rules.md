---
trigger: always_on
---

# Diretrizes Técnicas e Arquiteturais — Zorak HQs (Android)

## 1. Identidade, Stack e Padrões Obrigatórios
- **Nome do Aplicativo:** `Zorak HQs` (identificador de artefatos/arquivos: `zorak-hqs`, backup: `.zorak.json`).
- **Plataforma:** Android nativo (Kotlin, Jetpack Compose, Material 3, single-activity, single-module).
- **Bibliotecas:** Navigation Compose, MVVM (`ViewModel` + `StateFlow`), Room Database (KSP), DataStore Preferences, WorkManager, OkHttp3, `okhttp-dnsoverhttps`, Jsoup, Kotlinx Serialization JSON e Coil.
- **Zero Placeholders:** Proibido entregar `TODO()`, `// ...`, stubs vazios, dados mockados no fluxo principal ou resumos. Todo código gerado ou editado deve ser 100% completo e compilável.
- **Preservação de Código:** Ao editar arquivos existentes, nunca apague telas, rotas, entidades Room, textos legais ou configurações de tarefas anteriores.
- **Concorrência e Memória:** Rede, disco, Room, Jsoup e processamento de `Bitmap` devem rodar em `Dispatchers.IO` ou `Dispatchers.Default`. Sempre relance `CancellationException` em blocos `catch`. Aplique downsampling e reciclagem segura de `Bitmap` para evitar `OutOfMemoryError`.
- **UI Edge-to-Edge:** Respeite `WindowInsets` em todas as telas sem sobrepor status bar ou navigation bar.

## 2. Privacidade Zero-Dados (Conformidade LGPD) e Termos Legais
- **Coleta Zero (Zero-PII):** É estritamente proibido adicionar login proprietário, banco remoto de usuários, SDKs de analytics, telemetria, crash reporting com dados pessoais ou coleta de nome, e-mail, telefone ou ID de publicidade.
- **Backup sob Custódia Exclusiva do Usuário:** O progresso só pode ser salvo localmente (Room/DataStore), via Android Auto Backup nativo (`data_extraction_rules.xml` / `backup_rules.xml` excluindo `downloads/` e `cache/`), exportação manual `.zorak.json`, ou pasta oculta `appDataFolder` do Google Drive do próprio usuário (sem escopos de e-mail/perfil).
- **Conformidade Legal e Pix:** Preserve integralmente em `LegalConsentDialog`, `LegalScreen` e `SupportDeveloperScreen`:
  - Projeto independente e sem fins lucrativos.
  - O app não cria, não modifica, não hospeda e não distribui obras; atua apenas como cliente/agregador para fontes escolhidas pelo usuário.
  - Todos os direitos autorais e marcas pertencem integralmente aos autores, editores e donos dos sites de origem.
  - Doações via Pix (`AppConstants.kt` + `PixPayloadGenerator.kt` com CRC16-CCITT) são estritamente voluntárias para apoio técnico ao criador, não constituindo venda, assinatura ou acesso pago a conteúdo de terceiros.

## 3. Identidade Visual (Tema Marrom Material 3)
Use exclusivamente `MaterialTheme.colorScheme` definido em `ui/theme/Color.kt` e `ui/theme/Theme.kt`:
- **Modo Escuro Marrom (Padrão / Espresso):**
  - `primary`: `#6D4C41` | `onPrimary`: `#FFF8F5`
  - `primaryContainer`: `#4E342E` | `onPrimaryContainer`: `#EFEBE9`
  - `secondary`: `#A1887F` | `tertiary` (badge novo capítulo): `#D48C46`
  - `background`: `#16100E` | `surface`: `#221916` | `surfaceVariant`: `#322420`
  - `onBackground` / `onSurface`: `#EFEBE9`
- **Modo Claro Marrom (Pergaminho):**
  - `primary`: `#5D4037` | `background`: `#F5EFEA` | `surface`: `#EBE0D6` | `onSurface`: `#2C1E1A`

## 4. Arquitetura Multi-Fontes Desacoplada
- Telas e ViewModels nunca acessam URLs ou seletores de sites diretamente; tudo passa por `MangaSource` e `SourceRegistry`.
- **Camada 1 — `JsonConfigSource` (`assets/sources/*.json` + Room):** Prioritária para sites HTML padrão (Madara/WP, MangaStream/Themesia, CSS genérico) ou API JSON simples. Permite alterar `baseUrl`, seletores e headers via JSON remoto sem recompilar o APK. Suporta fallback de imagem (`data-src`, `data-lazy-src`, `data-original`, `src`) e resolução de URLs relativas contra `baseUrl`.
- **Camada 2 — Plugins Kotlin (`data/sources/impl/*.kt`):** Usar `ParsedHttpSource` apenas para sites com API complexa, GraphQL ou lógica JS que não caiba no schema JSON.

## 5. Bloqueador de Anúncios Integrado (DNS AdGuard + Filtro Local + WebView)
1. **DNS-over-HTTPS (DoH) no `OkHttpClient`:**
   - Usar `DnsOverHttps.Builder()` com `bootstrapClient` isolado (sem DoH acoplado).
   - Presets:
     - `ADGUARD_DEFAULT` (Padrão): `https://dns.adguard-dns.com/dns-query` (IPs bootstrap: `94.140.14.14`, `94.140.15.15`, `2a10:50c0::ad1:ff`, `2a10:50c0::ad2:ff`)
     - `ADGUARD_FAMILY`: `https://family.adguard-dns.com/dns-query` (`94.140.14.15`, `94.140.15.16`)
     - `CLOUDFLARE_SECURITY`: `https://security.cloudflare-dns.com/dns-query` (`1.1.1.2`, `1.0.0.2`)
     - `CUSTOM_DOH`: URL configurada pelo usuário
     - `SYSTEM_DNS`: Desativado (usa o DNS do Android)
2. **Filtro Local (`AdBlockEngine`):** Carrega `assets/adblock/default_hosts.txt` + lista remota + whitelist/blacklist do usuário em `HashSet<String>` thread-safe com matching por sufixo de domínio e contador persistido de bloqueios.
3. **Interceptação Dupla:**
   - `AdBlockInterceptor` no `OkHttpClient` retornando HTTP `204 No Content` sintético.
   - `WebViewResolverScreen`: intercepta anúncios em `shouldInterceptRequest` e bloqueia pop-ups/redirecionamentos externos em `shouldOverrideUrlLoading`, liberando o host da fonte atual e `challenges.cloudflare.com`.

## 6. Protocolo de Execução de Tarefas (`TASKS.md`)
Sempre que o usuário pedir a execução de uma tarefa:
1. Leia `TASKS.md` e localize a tarefa solicitada (ou a primeira marcada com `[ ]`).
2. Audite o código já existente vindo do AI Studio; corrija falhas e complete tudo que faltar sem quebrar recursos funcionais.
3. Implemente integralmente todos os requisitos técnicos da tarefa.
4. Execute o comando Gradle de validação da tarefa e corrija qualquer erro antes de concluir.
5. Atualize o marcador da tarefa em `TASKS.md` de `[ ]` para `[x]` e preencha `Resultado:` com os arquivos criados/alterados.
6. Não avance para a tarefa seguinte sem solicitação explícita do usuário.