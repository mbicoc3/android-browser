package com.example.feature.shield.engine

/**
 * Host parsing, `www.` normalization, and public-suffix eTLD+1 domain resolution for [OrbitFilterEngine].
 */
internal object ShieldDomainUtils {

    private val MULTI_LABEL_PUBLIC_SUFFIXES: Set<String> = hashSetOf(
        // UK
        "co.uk", "org.uk", "ac.uk", "gov.uk", "ltd.uk", "plc.uk", "me.uk", "net.uk", "sch.uk",
        // Bangladesh & South Asia
        "com.bd", "net.bd", "org.bd", "edu.bd", "gov.bd", "ac.bd", "mil.bd",
        "co.in", "net.in", "org.in", "firm.in", "gen.in", "ind.in", "ac.in", "edu.in", "gov.in", "res.in",
        "com.pk", "net.pk", "org.pk", "edu.pk", "gov.pk",
        "com.lk", "org.lk", "net.lk", "edu.lk", "gov.lk",
        "com.np", "org.np", "net.np", "edu.np", "gov.np",
        // Oceania & East Asia
        "com.au", "net.au", "org.au", "edu.au", "gov.au", "asn.au", "id.au",
        "co.nz", "net.nz", "org.nz", "govt.nz", "ac.nz", "geek.nz", "gen.nz", "kiwi.nz", "maori.nz", "school.nz",
        "co.jp", "ne.jp", "or.jp", "ac.jp", "ad.jp", "ed.jp", "go.jp", "gr.jp", "lg.jp",
        "co.kr", "or.kr", "ne.kr", "re.kr", "pe.kr", "go.kr", "ac.kr",
        "com.cn", "net.cn", "org.cn", "gov.cn", "edu.cn", "ac.cn",
        "com.tw", "org.tw", "net.tw", "edu.tw", "gov.tw",
        "com.hk", "org.hk", "net.hk", "edu.hk", "gov.hk",
        // Southeast Asia
        "com.sg", "net.sg", "org.sg", "edu.sg", "gov.sg",
        "com.my", "net.my", "org.my", "edu.my", "gov.my",
        "co.id", "web.id", "or.id", "ac.id", "go.id", "net.id", "sch.id",
        "co.th", "in.th", "ac.th", "go.th", "or.th", "net.th",
        "com.vn", "net.vn", "org.vn", "edu.vn", "gov.vn",
        "com.ph", "net.ph", "org.ph", "edu.ph", "gov.ph",
        "com.mm", "net.mm", "org.mm", "edu.mm", "gov.mm",
        "com.kh", "net.kh", "org.kh", "edu.kh", "gov.kh",
        // Europe, Middle East & Africa
        "co.za", "org.za", "net.za", "gov.za", "ac.za", "web.za",
        "com.ng", "org.ng", "net.ng", "edu.ng", "gov.ng",
        "co.ke", "or.ke", "ne.ke", "ac.ke", "go.ke",
        "co.zw", "org.zw", "ac.zw", "gov.zw",
        "com.eg", "net.eg", "org.eg", "edu.eg", "gov.eg",
        "com.sa", "net.sa", "org.sa", "edu.sa", "gov.sa",
        "co.il", "org.il", "net.il", "ac.il", "gov.il", "muni.il",
        "com.tr", "gen.tr", "org.tr", "net.tr", "edu.tr", "gov.tr", "bel.tr", "biz.tr", "info.tr",
        "com.ua", "org.ua", "net.ua", "edu.ua", "gov.ua",
        "com.ru", "net.ru", "org.ru", "pp.ru",
        "com.pl", "net.pl", "org.pl", "edu.pl", "gov.pl",
        "gouv.fr", "asso.fr", "nom.fr", "co.nl", "co.de", "com.de", "co.at", "or.at", "co.hu",
        // Americas
        "com.br", "net.br", "org.br", "gov.br", "edu.br",
        "com.mx", "org.mx", "net.mx", "edu.mx", "gob.mx",
        "com.ar", "org.ar", "net.ar", "edu.ar", "gov.ar", "gob.ar",
        "com.co", "net.co", "org.co", "edu.co", "gov.co",
        "com.pe", "org.pe", "net.pe", "edu.pe", "gob.pe",
        "com.ve", "org.ve", "net.ve", "edu.ve", "gob.ve",
        "com.ec", "org.ec", "net.ec", "edu.ec", "gob.ec",
        "com.uy", "org.uy", "net.uy", "edu.uy", "gub.uy",
        "com.py", "org.py", "net.py", "edu.py", "gov.py",
        "co.cr", "or.cr", "ac.cr", "go.cr",
        "com.do", "org.do", "net.do", "edu.do", "gob.do",
        "com.gt", "org.gt", "net.gt", "edu.gt", "gob.gt",
        "com.sv", "org.sv", "edu.sv", "gob.sv",
        "com.ni", "org.ni", "edu.ni", "gob.ni",
        "com.pa", "org.pa", "net.pa", "edu.pa", "gob.pa",
        // Shared multi-tenant hosting / PaaS / cloud public suffixes
        "github.io", "gitlab.io", "bitbucket.io",
        "pages.dev", "workers.dev", "r2.dev",
        "vercel.app", "netlify.app", "herokuapp.com", "appspot.com",
        "blogspot.com", "wordpress.com", "tumblr.com",
        "firebaseapp.com", "web.app", "azurewebsites.net",
        "cloudfront.net", "s3.amazonaws.com",
        "s3.us-east-1.amazonaws.com", "s3.us-west-2.amazonaws.com", "s3.eu-west-1.amazonaws.com",
        "compute.amazonaws.com", "fly.dev", "onrender.com",
        "glitch.me", "replit.dev", "stackblitz.io", "pythonanywhere.com", "eu.pythonanywhere.com",
        "eu.org", "uk.com", "us.com", "eu.com", "br.com", "cn.com", "de.com",
        "jpn.com", "ru.com", "za.com", "uk.net", "gb.net", "se.net"
    )

    fun normalizeHost(rawHost: String?): String? {
        if (rawHost.isNullOrBlank()) return null
        val lower = rawHost.trim().trimEnd('.').lowercase()
        val stripped = if (lower.startsWith("www.")) lower.substring(4) else lower
        return stripped.takeIf { it.isNotBlank() }
    }

    fun parseHostLower(rawUrl: String): String? {
        var start = 0
        var end = rawUrl.length
        while (start < end && rawUrl[start].isWhitespace()) start++
        while (end > start && rawUrl[end - 1].isWhitespace()) end--
        if (start >= end) return null

        val schemeSep = rawUrl.indexOf("://", start)
        if (schemeSep >= 0 && schemeSep < end) {
            start = schemeSep + 3
        } else if (start + 1 < end && rawUrl[start] == '/' && rawUrl[start + 1] == '/') {
            start += 2
        } else {
            val colonIdx = rawUrl.indexOf(':', start)
            if (colonIdx in start until end) return null
        }

        var authEnd = end
        for (i in start until end) {
            val c = rawUrl[i]
            if (c == '/' || c == '?' || c == '#') {
                authEnd = i
                break
            }
        }
        if (start >= authEnd) return null

        val atIdx = rawUrl.indexOf('@', start)
        if (atIdx in start until authEnd) {
            start = atIdx + 1
        }
        if (start >= authEnd) return null

        if (rawUrl[start] == '[') {
            val closeBracket = rawUrl.indexOf(']', start + 1)
            if (closeBracket !in (start + 1) until authEnd) return null
            return rawUrl.substring(start + 1, closeBracket).lowercase()
        }

        val portColon = rawUrl.indexOf(':', start)
        if (portColon in start until authEnd) {
            authEnd = portColon
        }
        if (start >= authEnd) return null

        return normalizeHost(rawUrl.substring(start, authEnd))
    }

    fun baseDomain(host: String): String {
        val clean = normalizeHost(host) ?: return host.trim().lowercase()
        if (clean.contains(':') || isIpv4(clean)) return clean

        val labels = clean.split('.').filter { it.isNotEmpty() }
        if (labels.size <= 2) return clean

        // Match longest known public suffix (3-label then 2-label), then add one registrable label.
        if (labels.size >= 4) {
            val threeLabelSuffix = "${labels[labels.size - 3]}.${labels[labels.size - 2]}.${labels[labels.size - 1]}"
            if (threeLabelSuffix in MULTI_LABEL_PUBLIC_SUFFIXES) {
                return labels.subList(labels.size - 4, labels.size).joinToString(".")
            }
        }
        val twoLabelSuffix = "${labels[labels.size - 2]}.${labels[labels.size - 1]}"
        if (twoLabelSuffix in MULTI_LABEL_PUBLIC_SUFFIXES) {
            return labels.subList(labels.size - 3, labels.size).joinToString(".")
        }
        return twoLabelSuffix
    }

    private fun isIpv4(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all { it.isDigit() }
        }
    }
}
