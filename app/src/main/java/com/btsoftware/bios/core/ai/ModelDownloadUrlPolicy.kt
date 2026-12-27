package com.btsoftware.bios.core.ai

import java.net.URI
import java.util.Locale

/**
 * URL policy for model downloads. The allowlist is deliberately exact: Hugging
 * Face uses several regional CDN and Xet endpoints, but arbitrary subdomains
 * and lookalike domains must not become download sources.
 *
 * Current endpoint references:
 * - https://huggingface.co/docs/hub/models-downloading#downloading-behind-a-proxy-or-firewall
 * - https://huggingface.co/.well-known/meta.json
 */
internal object ModelDownloadUrlPolicy {
    fun validate(value: String, requireResolvePath: Boolean): URI {
        val uri = URI(value)
        require(uri.scheme.equals("https", true)) { "Model download must use HTTPS" }
        require(uri.userInfo == null) { "Model URLs must not contain credentials" }
        require(uri.port == -1 || uri.port == HTTPS_PORT) {
            "Model download must use HTTPS port 443"
        }
        val host = uri.host?.lowercase(Locale.ROOT)
        require(!host.isNullOrEmpty() && host in ALLOWED_HOSTS) {
            "Model host is not allowlisted: ${host ?: "unknown"}"
        }
        if (requireResolvePath) require(uri.path?.contains("/resolve/") == true) {
            "Use a Hugging Face /resolve/ model URL"
        }
        return uri
    }

    private const val HTTPS_PORT = 443

    private val ALLOWED_HOSTS = setOf(
        // Hub and legacy endpoints.
        "huggingface.co",
        "hf.co",
        "cdn-lfs.huggingface.co",
        "cdn-lfs-us-1.huggingface.co",
        "cdn-lfs-eu-1.huggingface.co",
        "cas-bridge.xethub.hf.co",
        // Current Hub proxy/firewall table.
        "cas-server.xethub.hf.co",
        "cas-server.xethub-eu.hf.co",
        "transfer.xethub.hf.co",
        "transfer.xethub-eu.hf.co",
        "us.aws.cdn.hf.co",
        "us.gcp.cdn.hf.co",
        "cdn-lfs-us-1.hf.co",
        "cdn-lfs-eu-1.hf.co",
        // Additional exact CDN/LFS endpoints in Hugging Face's meta.json.
        "cdn-lfs.hf.co",
        "aws.cdn.hf.co",
        "us-east-1.aws.cdn.hf.co",
        "us-west-2.aws.cdn.hf.co",
        "eu-west-3.aws.cdn.hf.co",
        "ap-southeast-1.aws.cdn.hf.co",
        "us-east1.us.gcp.cdn.hf.co",
        "us-central1.us.gcp.cdn.hf.co",
        "us-west4.us.gcp.cdn.hf.co",
        "europe-west4.us.gcp.cdn.hf.co",
        "asia-southeast1.us.gcp.cdn.hf.co",
    )
}
