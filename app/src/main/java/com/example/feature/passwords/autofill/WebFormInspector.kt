package com.example.feature.passwords.autofill

import com.example.core.webengine.WebEngineSession
import com.example.feature.passwords.domain.DomainMatcher

/**
 * Engine-agnostic login autofill dispatcher delegating credential and generated-password
 * injection to [WebEngineSession] (handled natively in GeckoView via the Orbit Companion
 * WebExtension content script).
 */
object WebFormInspector {

    fun fillCredentials(
        session: WebEngineSession,
        expectedPageUrl: String,
        username: String,
        password: String,
        isIncognito: Boolean = false
    ) {
        val currentOrigin = DomainMatcher.parseOrigin(session.currentUrl)?.originKey
        val targetOrigin = DomainMatcher.parseOrigin(expectedPageUrl)?.originKey
        if (currentOrigin == null || currentOrigin != targetOrigin) return
        session.fillCredentials(
            expectedPageUrl = expectedPageUrl,
            username = username,
            password = password,
            isIncognito = isIncognito
        )
    }

    fun fillGeneratedPassword(
        session: WebEngineSession,
        expectedPageUrl: String,
        generatedPassword: String
    ) {
        val currentOrigin = DomainMatcher.parseOrigin(session.currentUrl)?.originKey
        val targetOrigin = DomainMatcher.parseOrigin(expectedPageUrl)?.originKey
        if (currentOrigin == null || currentOrigin != targetOrigin) return
        session.fillGeneratedPassword(
            expectedPageUrl = expectedPageUrl,
            generatedPassword = generatedPassword
        )
    }
}
