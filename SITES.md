# Fontes de MangÃ¡s / HQs â€” Zorak HQs

Cole abaixo as URLs dos sites para inspeÃ§Ã£o via `/browser` e integraÃ§Ã£o no app.
Para manutenÃ§Ã£o futura, altere `[ok]` para `[atualizar]` se algum site trocar de domÃ­nio ou layout.

## Lista de Sites
- [ok] https://nexustoons.com/ | Idioma: pt-br | IntegraÃ§Ã£o: plugin Kotlin `NexusToonsSource` (`nexustoons`, API `/api/mangas`, `/api/manga/{slug}`, `/api/chapter/{id}` com decodificador OrionCrypto)
- [ok] https://mangalivre.to/ | Idioma: pt-br | IntegraÃ§Ã£o: JSON declarativo `app/src/main/assets/sources/mangalivre.json` + `sources.json` (`MADARA_WP` SSR com `.listing-chapters-wrap .chapter-box`)

## Regras para o Agente
- Priorize arquivos declarativos JSON em `app/src/main/assets/sources/{id}.json` (compatÃ­veis com `JsonConfigSource`) e espelhe-os tambÃ©m em `sources.json` na raiz para futuras atualizaÃ§Ãµes OTA.
- Use classe Kotlin isolada em `data/sources/impl/{Nome}Source.kt` apenas se o site exigir lÃ³gica JS/GraphQL/API incompatÃ­vel com JSON.
- SÃ³ altere o status para `[ok]` apÃ³s validar HTTP 200 nas imagens de pÃ¡gina via teste automatizado.
