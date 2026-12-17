package com.example.ui.screens.legal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.data.local.AppPreferences
import com.example.data.local.PixDonationData
import com.example.data.local.UserSettings
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.util.AppConstants
import com.example.util.PixPayloadGenerator
import com.example.util.QrCodeGenerator
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LegalConsentDialog(
    onAccept: () -> Unit,
    onReadFullSection: (tabIndex: Int) -> Unit
) {
    AlertDialog(
        onDismissRequest = { /* Mandatory consent before use */ },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        ),
        containerColor = MaterialTheme.colorScheme.surface,
        icon = {
            Icon(
                imageVector = Icons.Default.VerifiedUser,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(34.dp)
            )
        },
        title = {
            Text(
                text = "Bem-vindo ao ${AppConstants.APP_NAME}",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Antes de começar, leia o resumo das nossas diretrizes de transparência e privacidade:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                ConsentBullet(
                    title = "Leitor Independente sem Fins Lucrativos",
                    body = "O ${AppConstants.APP_NAME} atua apenas como cliente/agregador independente sem fins lucrativos para fontes externas pré-configuradas. Não criamos, modificamos, hospedamos nem distribuímos HQs ou mangás em servidores próprios."
                )
                ConsentBullet(
                    title = "Direitos Autorais Respeitados",
                    body = "Todo conteúdo exibido pertence integralmente aos seus respectivos autores, editores e proprietários dos sites de origem. Apoie sempre os lançamentos oficiais."
                )
                ConsentBullet(
                    title = "Privacidade Zero-Dados (LGPD)",
                    body = "Não exigimos cadastro e não coletamos, vendemos ou armazenamos dados pessoais. Sua biblioteca e progresso ficam salvos localmente no seu dispositivo."
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    text = "Ler documentos completos:",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    TextButton(
                        onClick = { onReadFullSection(0) },
                        modifier = Modifier.testTag("consent_link_disclaimer")
                    ) {
                        Text("Aviso Legal", color = MaterialTheme.colorScheme.tertiary)
                    }
                    TextButton(
                        onClick = { onReadFullSection(1) },
                        modifier = Modifier.testTag("consent_link_terms")
                    ) {
                        Text("Termos de Uso", color = MaterialTheme.colorScheme.tertiary)
                    }
                    TextButton(
                        onClick = { onReadFullSection(2) },
                        modifier = Modifier.testTag("consent_link_privacy")
                    ) {
                        Text("Política de Privacidade", color = MaterialTheme.colorScheme.tertiary)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onAccept,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.tertiary,
                    contentColor = MaterialTheme.colorScheme.onTertiary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("legal_consent_accept_button")
            ) {
                Text("Li e Concordo")
            }
        }
    )
}

@Composable
private fun ConsentBullet(title: String, body: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.tertiary
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LegalScreen(
    initialTab: Int = 0,
    onBack: () -> Unit
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(initialTab.coerceIn(0, 2)) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Sobre, Termos e Privacidade", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = "${AppConstants.APP_NAME} v${BuildConfig.VERSION_NAME} • ${AppConstants.CREATOR_NAME}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("legal_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.tertiary
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Aviso Legal", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.testTag("legal_tab_disclaimer")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Termos de Uso", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.testTag("legal_tab_terms")
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    text = { Text("Privacidade", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.testTag("legal_tab_privacy")
                )
            }

            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                when (selectedTab) {
                    0 -> {
                        item {
                            LegalDocumentCard(
                                title = "Aviso Legal e Direitos Autorais (Isenção de Responsabilidade)",
                                paragraphs = listOf(
                                    "1. Natureza Independente e Sem Fins Lucrativos: O aplicativo ${AppConstants.APP_NAME} é um projeto independente de software cliente desenvolvido pela ${AppConstants.CREATOR_NAME}, distribuído gratuitamente e estritamente sem fins lucrativos.",
                                    "2. Atuação Exclusiva como Cliente / Agregador: O ${AppConstants.APP_NAME} atua apenas como cliente/agregador independente sem fins lucrativos para fontes externas pré-configuradas, exibindo páginas e mídias publicamente disponíveis em sites e APIs de terceiros.",
                                    "3. Ausência de Hospedagem ou Distribuição Própria: O ${AppConstants.APP_NAME} e seus desenvolvedores NÃO criam, NÃO produzem, NÃO traduzem, NÃO modificam, NÃO hospedam e NÃO distribuem obras, mangás, HQs, imagens ou capítulos em servidores próprios. Todo download offline ocorre diretamente entre o dispositivo do usuário e o respectivo site de origem.",
                                    "4. Propriedade Intelectual e Direitos Autorais: Todos os direitos autorais, marcas registradas, personagens, ilustrações, traduções e demais direitos de propriedade intelectual de todo conteúdo exibido pertencem integralmente aos seus respectivos autores, editores e proprietários dos sites de origem.",
                                    "5. Apoio às Obras Oficiais e Remoção de Conteúdo (DMCA / Direitos Autorais): Recomendamos fortemente que todos os leitores apoiem os autores e editores adquirindo edições oficiais físicas ou digitais sempre que disponíveis. Como o ${AppConstants.APP_NAME} não hospeda nenhum arquivo em servidores próprios, detentores de direitos autorais devem direcionar eventuais solicitações de remoção diretamente aos administradores e provedores dos respectivos sites de origem onde o conteúdo se encontra hospedado. Para questões técnicas referentes exclusivamente ao software cliente, o contato é ${AppConstants.CONTACT_EMAIL}."
                                )
                            )
                        }
                    }
                    1 -> {
                        item {
                            LegalDocumentCard(
                                title = "Termos de Uso — ${AppConstants.APP_NAME}",
                                paragraphs = listOf(
                                    "1. Aceitação e Uso Pessoal Não Comercial: Ao utilizar o ${AppConstants.APP_NAME}, você declara estar ciente de que o software destina-se exclusivamente ao uso pessoal, privado e não comercial. É vedada a revenda, redistribuição comercial ou uso do aplicativo para fins ilícitos.",
                                    "2. Fontes Externas Pré-Configuradas: O ${AppConstants.APP_NAME} atua como cliente/agregador independente para fontes externas pré-configuradas, cabendo ao usuário apenas ativar ou desativar quais conectores deseja consultar. O acesso ao conteúdo desses domínios externos requer o respeito às leis aplicáveis em sua jurisdição e aos termos de serviço de cada site de origem.",
                                    "3. Arquivos Locais Importados: A importação de arquivos .CBZ, .ZIP ou pastas de imagens do armazenamento local é de inteira responsabilidade do usuário, que deve assegurar possuir direito legítimo de leitura sobre os arquivos armazenados em seu dispositivo.",
                                    "4. Fornecimento \"No Estado em Que Se Encontra\" (As-Is): O software é fornecido \"no estado em que se encontra\" e \"conforme disponibilidade\", sem garantias expressas ou implícitas de funcionamento ininterrupto, compatibilidade permanente com sites externos ou disponibilidade contínua de fontes de terceiros, que podem alterar sua estrutura HTML/API ou sair do ar a qualquer momento.",
                                    "5. Atualizações dos Termos: Estes Termos podem ser atualizados em novas versões do aplicativo para refletir melhorias técnicas ou adequações legais, permanecendo sempre disponíveis para consulta na seção Configurações → Sobre, Termos e Privacidade."
                                )
                            )
                        }
                    }
                    else -> {
                        item {
                            LegalDocumentCard(
                                title = "Política de Privacidade (Zero Coleta de Dados / LGPD)",
                                paragraphs = listOf(
                                    "1. Compromisso Zero-Dados (Lei nº 13.709/2018 — LGPD): O ${AppConstants.APP_NAME} foi projetado sob o princípio de privacidade por padrão (Privacy by Design). O aplicativo NÃO solicita criação de conta proprietária, NÃO exige login e NÃO coleta, armazena, rastreia, analisa, vende ou compartilha quaisquer dados pessoais ou sensíveis em servidores do desenvolvedor.",
                                    "2. Armazenamento Estritamente Local: Sua biblioteca de favoritos, histórico de leitura, marcadores de páginas, configurações do leitor, preferências de fontes e capítulos baixados ficam gravados exclusivamente no armazenamento interno do seu dispositivo (banco de dados Room e DataStore).",
                                    "3. Backup Nativo do Android e Exportação Manual (.zorak.json): Quando o Backup Automático do Android está habilitado nas configurações do seu sistema, apenas o banco leve de biblioteca/progresso e preferências (excluindo downloads pesados e cache) pode ser copiado de forma criptografada para a sua própria conta Google pelo sistema operacional Android. Da mesma forma, backups manuais exportados no formato .zorak.json permanecem integralmente sob controle e posse exclusiva do usuário.",
                                    "4. Conexões Diretas com Sites de Terceiros: Ao navegar em catálogos, ler capítulos ou usar o resolvedor WebView, seu dispositivo comunica-se diretamente com os servidores das fontes externas pré-configuradas. Cookies (como cf_clearance) são salvos apenas localmente no dispositivo para manter a sessão e podem ser apagados a qualquer momento em Configurações → Limpar Cookies. As práticas de privacidade desses sites externos seguem as políticas dos respectivos domínios.",
                                    "5. Ranking de Leitores (Anônimo e Opcional): Quando a opção \"Participar do Ranking de Leitores\" está ativada nas Configurações, o aplicativo envia ao servidor de ranking apenas um identificador aleatório anônimo (UUIDv4 gerado localmente), o apelido escolhido pelo usuário e hashes criptográficos irreversíveis (SHA-256) de capítulos concluídos organicamente no leitor para contabilização das posições Diária, Semanal e Global. Nenhum título de obra, URL em texto claro, capa, e-mail, ANDROID_ID ou dado pessoal identificável (PII) é enviado. Você pode desativar o Ranking a qualquer momento em Configurações → Ranking de Leitores.",
                                    "6. Permissões Mínimas: O aplicativo solicita apenas permissões técnicas estritamente necessárias (acesso à rede para leitura, notificações opcionais no Android 13+ para alertas de capítulos/downloads e acesso mediado pelo sistema via MediaStore/Storage Access Framework para salvar páginas ou importar backups/CBZ, sem acesso irrestrito aos seus arquivos)."
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LegalDocumentCard(
    title: String,
    paragraphs: List<String>
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Gavel,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            paragraphs.forEach { para ->
                Text(
                    text = para,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun DonationCard(
    onCopiedMessage: (String) -> Unit,
    onOpenDetails: (() -> Unit)? = null,
    donationPix: PixDonationData = PixDonationData(),
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val pixEmvPayload = remember(donationPix) {
        PixPayloadGenerator.generatePixCopiaECola(
            pixKey = donationPix.pixKey,
            recipientName = donationPix.recipientName,
            city = donationPix.city
        )
    }

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.75f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.surface
                        )
                    )
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiary,
                    shape = MaterialTheme.shapes.small
                ) {
                    Box(modifier = Modifier.padding(8.dp)) {
                        Icon(
                            imageVector = Icons.Default.Favorite,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Apoiar o ${AppConstants.APP_NAME} (Pix)",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${AppConstants.CREATOR_NAME} • ${donationPix.pixKeyType}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Chave Pix (${donationPix.pixKeyType}):",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Text(
                        text = donationPix.pixKey,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("pix_key_value")
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = {
                        copyToClipboard(context, "Chave Pix Zorak HQs", donationPix.pixKey)
                        onCopiedMessage("Chave Pix copiada para a área de transferência!")
                    },
                    modifier = Modifier.weight(1f).testTag("pix_copy_key_button")
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Copiar Chave Pix", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                Button(
                    onClick = {
                        copyToClipboard(context, "Pix Copia e Cola Zorak HQs", pixEmvPayload)
                        onCopiedMessage("Código EMV Pix Copia e Cola copiado!")
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.tertiary,
                        contentColor = MaterialTheme.colorScheme.onTertiary
                    ),
                    modifier = Modifier.weight(1f).testTag("pix_copy_emv_button")
                ) {
                    Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Copia e Cola", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            if (onOpenDetails != null) {
                OutlinedButton(
                    onClick = onOpenDetails,
                    modifier = Modifier.fillMaxWidth().testTag("pix_open_support_screen")
                ) {
                    Text("Ver QR Code e Pix Copia e Cola")
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))

            Text(
                text = "O Zorak HQs é gratuito e sem fins lucrativos. Qualquer contribuição via Pix é uma doação estritamente voluntária destinada apenas a apoiar o desenvolvedor na manutenção técnica do aplicativo. Doações não representam compra, assinatura, pagamento por acesso a HQs/mangás nem concedem privilégios sobre conteúdos de terceiros.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SupportDeveloperScreen(
    preferences: AppPreferences? = null,
    onBack: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val settingsState = if (preferences != null) {
        preferences.settingsFlow.collectAsStateWithLifecycle(initialValue = UserSettings())
    } else {
        null
    }
    val donationPix = settingsState?.value?.donationPix ?: PixDonationData()
    val pixEmvPayload = remember(donationPix) {
        PixPayloadGenerator.generatePixCopiaECola(
            pixKey = donationPix.pixKey,
            recipientName = donationPix.recipientName,
            city = donationPix.city
        )
    }
    val qrMatrix = remember(pixEmvPayload) {
        QrCodeGenerator.encodeMatrix(pixEmvPayload)
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Apoiar o ${AppConstants.APP_NAME}", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("support_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { innerPadding ->
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            item {
                DonationCard(
                    donationPix = donationPix,
                    onCopiedMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } }
                )
            }
            if (qrMatrix != null) {
                item {
                    Card(
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.QrCode2,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.tertiary
                                )
                                Text(
                                    text = "QR Code Pix (EMV BR Code)",
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }
                            Surface(
                                color = Color.White,
                                shape = MaterialTheme.shapes.medium,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Box(modifier = Modifier.padding(14.dp)) {
                                    Canvas(
                                        modifier = Modifier
                                            .size(216.dp)
                                            .testTag("pix_qr_code")
                                            .semantics {
                                                contentDescription = "QR Code Pix para apoio voluntário ao ${AppConstants.APP_NAME}"
                                            }
                                    ) {
                                        val matrixWidth = qrMatrix.width
                                        val matrixHeight = qrMatrix.height
                                        val cellWidth = size.width / matrixWidth.toFloat()
                                        val cellHeight = size.height / matrixHeight.toFloat()
                                        val moduleColor = Color(0xFF16100E)
                                        for (y in 0 until matrixHeight) {
                                            for (x in 0 until matrixWidth) {
                                                if (qrMatrix.get(x, y)) {
                                                    drawRect(
                                                        color = moduleColor,
                                                        topLeft = Offset(x * cellWidth, y * cellHeight),
                                                        size = Size(cellWidth + 0.5f, cellHeight + 0.5f)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            Text(
                                text = "Escaneie com o aplicativo do seu banco para realizar uma doação voluntária no valor que desejar.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.PrivacyTip, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                            Text("Payload EMV Pix Copia e Cola (CRC16-CCITT)", style = MaterialTheme.typography.titleSmall)
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = pixEmvPayload,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .padding(12.dp)
                                    .testTag("pix_emv_payload")
                            )
                        }
                        Text(
                            text = "Recebedor: ${donationPix.recipientName} • Cidade: ${donationPix.city}\nContato técnico: ${AppConstants.CONTACT_EMAIL}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.testTag("pix_recipient_info")
                        )
                    }
                }
            }
        }
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}
