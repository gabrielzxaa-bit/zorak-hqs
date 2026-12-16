# Guia de Fontes — Zorak HQs (`SOURCES_GUIDE.md`)

O **Zorak HQs** utiliza uma arquitetura multi-fontes totalmente desacoplada que separa as telas/ViewModels dos sites de origem por meio da interface `MangaSource` e do registro central `SourceRegistry`.

Você pode adicionar novas fontes de duas formas:
1. **Sem recompilar código (Recomendado):** criando/importando definições JSON consumidas pela engine `JsonConfigSource`.
2. **Plugin nativo em Kotlin:** estendendo `ParsedHttpSource` ou implementando `MangaSource` em `data/sources/impl/` e registrando no `SourceRegistry.kt`.

---

## 1. Schema JSON da `SourceDefinition`

Cada fonte declarativa segue o contrato `SourceDefinition` (`app/src/main/java/com/example/data/sources/JsonConfigSource.kt`):

```json
{
  "id": "meu_site_exemplo",
  "name": "Meu Site Exemplo",
  "baseUrl": "https://exemplo.com",
  "language": "pt-br",
  "preset": "MADARA_WP",
  "enabled": true,
  "displayOrder": 10,
  "supportsLatest": true,
  "popularPath": "/manga/page/{page}/?m_orderby=views",
  "latestPath": "/manga/page/{page}/?m_orderby=latest",
  "searchPath": "/page/{page}/?s={query}&post_type=wp-manga",
  "headers": {
    "Referer": "https://exemplo.com/",
    "User-Agent": "Opcional — se omitido usa o User-Agent global"
  },
  "selectors": {
    "listItem": "div.page-item-detail",
    "listTitle": "div.post-title h3 a",
    "listUrl": "div.post-title a",
    "listCover": "div.item-thumb img",
    "listCoverAttr": "data-src",
    "nextPage": "a.nextpostslink",
    "detailTitle": "div.post-title h1",
    "detailAuthor": "div.author-content a",
    "detailArtist": "div.artist-content a",
    "detailDescription": "div.summary__content",
    "detailStatus": "div.post-status div.summary-content",
    "detailGenres": "div.genres-content a",
    "detailCover": "div.summary_image img",
    "detailCoverAttr": "data-src",
    "chapterItem": "li.wp-manga-chapter",
    "chapterTitle": "a",
    "chapterUrl": "a",
    "chapterDate": "span.chapter-release-date",
    "chapterNumberRegex": "(?:cap[ií]tulo|cap\\.?|ch\\.?)\\s*([0-9]+(?:\\.[0-9]+)?)",
    "pageImage": "div.reading-content img.wp-manga-chapter-img",
    "pageImageAttr": "data-src"
  },
  "notes": "Observações opcionais sobre a fonte."
}
```

### Presets suportados (`preset`)
- `GENERIC_CSS`: Todos os seletores são definidos manualmente em `selectors`.
- `MADARA_WP`: Pré-preenche automaticamente os seletores padrão de sites WordPress Madara (`div.page-item-detail`, `li.wp-manga-chapter`, `div.reading-content img`). Campos preenchidos em `selectors` sobrescrevem o padrão.
- `MANGASTREAM`: Pré-preenche os seletores padrão de temas MangaStream/Themesia (`div.bsx`, `div.tt`, `div#chapterlist li`, `div#readerarea img`).
- `JSON_API`: Faz requisições GET que retornam JSON para catálogo, detalhes, capítulos e páginas, navegando com dot-paths configuráveis em `selectors`:
  - `jsonItemsPath` (padrão `"data"` — também aceita array JSON na raiz)
  - `jsonTitleField` (padrão `"title"`)
  - `jsonUrlField` (padrão `"url"`)
  - `jsonCoverField` (padrão `"cover"`)
  - `jsonDetailsPath` (padrão `""`, com fallback automático para `"data"` ou raiz)
  - `jsonDescriptionField` (padrão `"description"`), `jsonAuthorField` (`"author"`), `jsonArtistField` (`"artist"`), `jsonStatusField` (`"status"`), `jsonGenresField` (`"genres"`)
  - `jsonChaptersPath` (padrão `"chapters"`), `jsonChapterTitleField`, `jsonChapterUrlField`, `jsonChapterNumberField` (padrão `"chapter"`)
  - `jsonPagesPath` (padrão `"pages"`), `jsonPageUrlField` (fallback automático para `url`, `src`, `image`, `imageUrl` ou strings diretas)

### Placeholders nas rotas
- `{page}`: substituído pelo número da página (`1`, `2`, `3`...).
- `{query}`: substituído pelo termo de pesquisa já codificado em UTF-8 (`URLEncoder`).

### Fallback automático de atributos de imagem e datas
Ao extrair capas e páginas de capítulos, `ParsedHttpSource.extractImageUrl()` ignora placeholders (`data:image`, `about:blank`, `javascript:`) e tenta automaticamente na ordem:
1. Atributo configurado em `listCoverAttr` / `detailCoverAttr` / `pageImageAttr`
2. `data-src`
3. `data-lazy-src`
4. `data-original`
5. `data-cfsrc`
6. `data-url` / `data-full-url`
7. `data-srcset` / `data-lazy-srcset` / `srcset` (primeira URL)
8. `src`

Todas as URLs relativas (`/uploads/capa.jpg` ou `//cdn.site.com/p1.jpg`) são resolvidas automaticamente contra `baseUrl`. Datas extraídas via `chapterDate` suportam ISO-8601, `dd/MM/yyyy`, `MM/dd/yyyy`, meses por extenso (PT/EN) e datas relativas (`hoje`, `ontem`, `2 horas atrás`, `3 days ago`).

### Regras de validação e segurança no `SourceRegistry`
- IDs reservados (`mangadex_native`, `local_storage`) não podem ser sobrescritos por JSON externo.
- `baseUrl` deve começar obrigatoriamente com `https://` ou `http://`.
- O editor em **Gerenciador de Fontes** oferece modo **Formulário** e **JSON Bruto** sincronizados em tempo real, além de importação/exportação `.json` e sincronização por URL remota.

---

## 2. Importação em Lote e Repositório Remoto (GitHub Raw)

O aplicativo aceita importar:
- Um único objeto `SourceDefinition` JSON;
- Um array JSON `[ { ... }, { ... } ]`;
- Um objeto wrapper `{ "sources": [ { ... }, { ... } ] }`.

Você pode:
- Colocar arquivos `.json` em `app/src/main/assets/sources/` (carregados automaticamente na primeira execução);
- Importar localmente em **Configurações → Gerenciador de Fontes → Importar JSON**;
- Configurar uma URL remota (ex: GitHub Raw) em **Configurações → Repositório Remoto de Fontes** para atualizar várias fontes simultaneamente.

---

## 3. Registrando uma Fonte Nativa Kotlin no `SourceRegistry.kt`

Quando um site exigir lógica complexa (criptografia de URLs, paginação POST ou API autenticada), crie uma classe em `app/src/main/java/com/example/data/sources/impl/`:

```kotlin
class MinhaFonteNativa(networkClient: NetworkClient) : ParsedHttpSource(networkClient) {
    override val id = "minha_fonte_nativa"
    override val name = "Minha Fonte"
    override val baseUrl = "https://meusite.com"
    override val language = "pt-br"
    override val supportsLatest = true
    // Implemente listSelector, parseListElement, parseDetails, chapterListSelector, parseChapterElement, parsePageUrls
}
```

Em seguida, registre-a no mapa `nativeSources` em `app/src/main/java/com/example/data/sources/SourceRegistry.kt`:

```kotlin
private val nativeSources: Map<String, MangaSource> = mapOf(
    MangaDexSource.SOURCE_ID to MangaDexSource(networkClient, preferredLanguageProvider),
    "minha_fonte_nativa" to MinhaFonteNativa(networkClient)
)
```

---

## 4. Testando e Resolvendo Cloudflare

No **Gerenciador de Fontes**, cada fonte possui dois botões de diagnóstico:
- **Testar Fonte (ícone de diagnóstico):** executa o pipeline sequencial de 7 etapas (`getPopular` → `getLatest` → `search` → `getMangaDetails` → `getChapters` → `getPageUrls` → verificação HTTP da 1ª imagem), exibindo código HTTP, latência em `ms`, contagem de itens, URL exata e log detalhado de falha.
- **WebView Resolver (ícone de globo):** abre o site na `WebView` nativa com o mesmo `User-Agent` do `OkHttpClient`, bloqueador de anúncios e pop-ups integrado, permitindo resolver desafios anti-bot/Cloudflare (`challenges.cloudflare.com`) e sincronizar `cf_clearance` e cookies diretamente no `PersistentCookieJar`.
