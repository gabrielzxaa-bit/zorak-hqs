package com.example.data.network

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetAddress
import java.util.Locale
import java.util.concurrent.TimeUnit

enum class DnsProvider(
    val label: String,
    val description: String,
    val dohUrl: String?,
    val bootstrapIps: List<String>
) {
    ADGUARD_DEFAULT(
        label = "AdGuard Padrão",
        description = "Bloqueia anúncios e rastreadores via DoH (Padrão)",
        dohUrl = "https://dns.adguard-dns.com/dns-query",
        bootstrapIps = listOf(
            "94.140.14.14",
            "94.140.15.15",
            "2a10:50c0::ad1:ff",
            "2a10:50c0::ad2:ff"
        )
    ),
    ADGUARD_FAMILY(
        label = "AdGuard Família",
        description = "Bloqueia anúncios, rastreadores e conteúdo adulto via DoH",
        dohUrl = "https://family.adguard-dns.com/dns-query",
        bootstrapIps = listOf(
            "94.140.14.15",
            "94.140.15.16",
            "2a10:50c0::bad1:ff",
            "2a10:50c0::bad2:ff"
        )
    ),
    CLOUDFLARE_SECURITY(
        label = "Cloudflare Segurança",
        description = "Bloqueia malware e phishing via DoH (1.1.1.2)",
        dohUrl = "https://security.cloudflare-dns.com/dns-query",
        bootstrapIps = listOf(
            "1.1.1.2",
            "1.0.0.2",
            "2606:4700:4700::1112",
            "2606:4700:4700::1002"
        )
    ),
    CUSTOM_DOH(
        label = "DoH Customizado",
        description = "Usa uma URL DNS-over-HTTPS personalizada",
        dohUrl = null,
        bootstrapIps = emptyList()
    ),
    SYSTEM_DNS(
        label = "DNS do Sistema",
        description = "Desativa o DoH interno e usa o DNS padrão do Android",
        dohUrl = null,
        bootstrapIps = emptyList()
    )
}

/**
 * Delegating OkHttp [Dns] implementation that allows live switching of DoH providers
 * without recreating the shared [OkHttpClient] or Coil [coil.ImageLoader].
 */
class SwitchableDns(initialDns: Dns = Dns.SYSTEM) : Dns {
    @Volatile
    private var currentDelegate: Dns = initialDns

    fun updateDelegate(newDns: Dns) {
        currentDelegate = newDns
    }

    fun current(): Dns = currentDelegate

    override fun lookup(hostname: String): List<InetAddress> {
        val normalized = hostname.trim().lowercase(Locale.ROOT).trimEnd('.')
        if (normalized == "localhost" ||
            normalized == "localhost.localdomain" ||
            normalized.endsWith(".localhost")
        ) {
            return Dns.SYSTEM.lookup(hostname)
        }
        return currentDelegate.lookup(hostname)
    }
}

object DnsProviderFactory {

    /**
     * Isolated bootstrap client with standard system DNS and no AdBlock interceptor,
     * required by [DnsOverHttps] to prevent circular resolution.
     */
    private val bootstrapClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(Dns.SYSTEM)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    fun isValidDohUrl(rawUrl: String): Boolean {
        val parsed = rawUrl.trim().toHttpUrlOrNull() ?: return false
        return parsed.scheme.equals("https", ignoreCase = true) && parsed.host.isNotBlank()
    }

    fun createDns(
        provider: DnsProvider,
        customDohUrl: String = ""
    ): Dns {
        if (provider == DnsProvider.SYSTEM_DNS) {
            return Dns.SYSTEM
        }

        val targetUrl = when (provider) {
            DnsProvider.CUSTOM_DOH -> customDohUrl.trim()
            else -> provider.dohUrl.orEmpty()
        }

        val parsedUrl = targetUrl.toHttpUrlOrNull()
        if (parsedUrl == null || !parsedUrl.scheme.equals("https", ignoreCase = true)) {
            return Dns.SYSTEM
        }

        val builder = DnsOverHttps.Builder()
            .client(bootstrapClient)
            .url(parsedUrl)
            .includeIPv6(true)

        val bootstrapAddresses = provider.bootstrapIps.mapNotNull { ip ->
            runCatching { InetAddress.getByName(ip) }.getOrNull()
        }
        if (bootstrapAddresses.isNotEmpty()) {
            builder.bootstrapDnsHosts(bootstrapAddresses)
        }

        return builder.build()
    }
}
