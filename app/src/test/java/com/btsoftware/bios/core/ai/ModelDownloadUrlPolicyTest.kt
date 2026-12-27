package com.btsoftware.bios.core.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ModelDownloadUrlPolicyTest {
    @Test
    fun acceptsHubAndDocumentedRegionalDownloadHosts() {
        val hosts = listOf(
            "huggingface.co",
            "hf.co",
            "cdn-lfs.hf.co",
            "cdn-lfs-us-1.hf.co",
            "cdn-lfs-eu-1.hf.co",
            "us.aws.cdn.hf.co",
            "us.gcp.cdn.hf.co",
            "cas-server.xethub.hf.co",
            "cas-server.xethub-eu.hf.co",
            "transfer.xethub.hf.co",
            "transfer.xethub-eu.hf.co",
        )
        hosts.forEach { host ->
            val uri = ModelDownloadUrlPolicy.validate("https://$host/model.litertlm", false)
            assertEquals(host, uri.host)
        }
    }

    @Test
    fun retainsLegacyHuggingFaceEndpoints() {
        listOf(
            "cdn-lfs.huggingface.co",
            "cdn-lfs-us-1.huggingface.co",
            "cdn-lfs-eu-1.huggingface.co",
            "cas-bridge.xethub.hf.co",
        ).forEach { host ->
            ModelDownloadUrlPolicy.validate("https://$host/model.litertlm", false)
        }
    }

    @Test
    fun acceptsExplicitHttpsPort443() {
        val uri = ModelDownloadUrlPolicy.validate(
            "https://huggingface.co:443/org/model/resolve/main/model.litertlm",
            true,
        )
        assertEquals(443, uri.port)
    }

    @Test
    fun rejectsUnlistedLookalikeAndTrailingDotHosts() {
        listOf(
            "https://example.com/model.litertlm",
            "https://huggingface.co.example.com/model.litertlm",
            "https://huggingface.co.evil.example/model.litertlm",
            "https://evil-huggingface.co/model.litertlm",
            "https://us.aws.cdn.hf.co.evil.example/model.litertlm",
            "https://huggingface.co./model.litertlm",
        ).forEach { url -> assertRejected(url) }
    }

    @Test
    fun rejectsNonHttpsCredentialsAndOtherPorts() {
        listOf(
            "http://huggingface.co/model.litertlm",
            "https://user:password@huggingface.co/model.litertlm",
            "https://huggingface.co:8443/model.litertlm",
        ).forEach { url -> assertRejected(url) }
    }

    @Test
    fun initialModelUrlRequiresResolvePathButRedirectUrlDoesNot() {
        val resolveUrl = "https://huggingface.co/org/model/resolve/main/model.litertlm"
        ModelDownloadUrlPolicy.validate(resolveUrl, true)
        assertRejected(resolveUrl.replace("/resolve/", "/blob/"), true)
        ModelDownloadUrlPolicy.validate(
            "https://cdn-lfs-us-1.hf.co/signed/model.litertlm",
            false,
        )
    }

    @Test
    fun rejectedHostIsIncludedInDiagnostic() {
        val error = assertRejected("https://cdn-lfs-us-2.hf.co/model.litertlm")
        assertTrue(error.message.orEmpty().contains("cdn-lfs-us-2.hf.co"))
    }

    private fun assertRejected(
        value: String,
        requireResolvePath: Boolean = false,
    ): IllegalArgumentException {
        try {
            ModelDownloadUrlPolicy.validate(value, requireResolvePath)
            fail("Expected URL to be rejected: $value")
        } catch (error: IllegalArgumentException) {
            return error
        }
        throw AssertionError("Unreachable")
    }
}
