# Fontes de Mangás / HQs — Zorak HQs

Cole abaixo as URLs dos sites para inspeção via `/browser` e integração no app.
Para manutenção futura, altere `[ok]` para `[atualizar]` se algum site trocar de domínio ou layout.

## Lista de Sites
- [ok] https://nexustoons.com/ | Idioma: pt-br | Integração: plugin Kotlin `NexusToonsSource` (`nexustoons`, API `/api/mangas`, `/api/manga/{slug}`, `/api/chapter/{id}` com decodificador OrionCrypto)
- [ok] https://mangalivre.to/ | Idioma: pt-br | Integração: JSON declarativo `app/src/main/assets/sources/mangalivre.json` + `sources.json` (`MADARA_WP` SSR com `.listing-chapters-wrap .chapter-box`)
- [ok] https://mangafire.to/ | Idioma: pt-br | Integração: plugin Kotlin `MangaFireSource` (`mangafire`, API `/api/titles`, `/api/titles/{hid}/chapters`, `/api/chapters/{id}` com assinatura `vrf`)

## Regras para o Agente
- Priorize arquivos declarativos JSON em `app/src/main/assets/sources/{id}.json` (compatíveis com `JsonConfigSource`) e espelhe-os também em `sources.json` na raiz para futuras atualizações OTA.
- Use classe Kotlin isolada em `data/sources/impl/{Nome}Source.kt` apenas se o site exigir lógica JS/GraphQL/API incompatível com JSON.
- Só altere o status para `[ok]` após validar HTTP 200 nas imagens de página via teste automatizado.