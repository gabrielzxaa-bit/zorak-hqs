# Guia de Assinatura, Releases e Atualizações OTA — Zorak HQs

Este guia explica como configurar a assinatura persistente do APK (`io.github.gabrielzxaabit.zorakhqs`), disparar releases automáticas na nuvem via GitHub Actions e publicar atualizações instantâneas (OTA) de fontes, AdBlock e dados de doação Pix sem recompilar o aplicativo.

---

## 1. Gerar a Keystore Persistente (apenas uma vez)

Para que futuras atualizações instalem por cima da versão anterior sem perder os dados do usuário no Android, todas as releases devem usar a **mesma keystore**.

Execute no terminal (JDK 21 / `keytool` no PATH):

```bash
keytool -genkeypair -v \
  -keystore zorak-release.jks \
  -alias zorak \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000
```

> **Importante:** Guarde o arquivo `zorak-release.jks` e as senhas em local seguro (cofre de senhas). Nunca faça commit de `zorak-release.jks` nem de `keystore.properties` (ambos estão no `.gitignore`).

---

## 2. Converter a Keystore para Base64

### Windows (PowerShell)
```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("zorak-release.jks")) | Set-Clipboard
```

### Linux / macOS
```bash
base64 -w 0 zorak-release.jks
```

---

## 3. Configurar Secrets no GitHub

No repositório **`gabrielzxaa-bit/zorak-hqs`**, acesse:
**Settings → Secrets and variables → Actions → New repository secret**

Cadastre os 4 secrets abaixo:

| Secret | Valor |
|---|---|
| `KEYSTORE_BASE64` | Conteúdo Base64 gerado no passo 2 |
| `KEYSTORE_PASSWORD` | Senha da keystore (`storePassword`) |
| `KEY_ALIAS` | Alias da chave (ex.: `zorak`) |
| `KEY_PASSWORD` | Senha da chave (`keyPassword`) |

---

## 4. Disparar uma Nova Release na Nuvem (GitHub Actions)

O workflow [`.github/workflows/release-apk.yml`](.github/workflows/release-apk.yml) roda testes unitários, compila `assembleRelease` assinado com `zorak-release.jks`, gera `zorak-hqs-vX.Y.Z.apk`, calcula o `SHA-256`, publica na aba **Releases**, apaga os arquivos temporários da keystore (`if: always()`) e atualiza automaticamente o bloco `app` em `update-manifest.json` na branch `main` (preservando `donation`, `sources` e `adblock`).

### Opção A — Via Tag Git
```bash
git tag v1.0.1
git push origin v1.0.1
```

### Opção B — Manual pelo GitHub (`workflow_dispatch`)
1. Abra **Actions → Release Zorak HQs APK → Run workflow**.
2. Preencha `version_name` (ex.: `1.0.1`), `changelog` e, opcionalmente, `version_code` e `mandatory`.
3. Clique em **Run workflow**.

> **Regra automática de `versionCode`:** quando omitido, o workflow calcula `major * 10000 + minor * 100 + patch` (ex.: `1.0.0` → `10000`, `1.0.1` → `10001`, `1.2.0` → `10200`).

---

## 5. Build Release Assinado Local (Opcional)

Crie `keystore.properties` na raiz do projeto (ignorado pelo Git):

```properties
storeFile=zorak-release.jks
storePassword=SUA_SENHA_STORE
keyAlias=zorak
keyPassword=SUA_SENHA_KEY
```

Compile informando versão:

```powershell
.\gradlew.bat assembleRelease -PappVersionCode=10000 -PappVersionName=1.0.0
```

Se `keystore.properties` não existir localmente, o Gradle faz fallback seguro para a assinatura `debug`.

---

## 6. Atualizações Instantâneas OTA (Sem Novo APK)

O aplicativo consulta exclusivamente:
`https://raw.githubusercontent.com/gabrielzxaa-bit/zorak-hqs/main/update-manifest.json`

- **Atualizar Fontes JSON:** edite `sources.json` na raiz e incremente `sources.version` em `update-manifest.json`.
- **Atualizar Lista AdBlock:** edite `adblock-hosts.txt` na raiz e incremente `adblock.version` em `update-manifest.json`.
- **Atualizar Chave Pix (Opcional):** edite o bloco `donation` em `update-manifest.json` respeitando os limites EMV (`pixKey` não vazia e até 77 bytes, `pixKeyType` não vazio, `recipientName` até 25 caracteres, `city` até 15 caracteres). Na próxima sincronização, o app valida e atualiza automaticamente o QR Code e o Pix Copia e Cola mantendo fallback seguro para os dados padrão em caso de campos inválidos ou ausentes.
