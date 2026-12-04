package com.meetily.mobile

import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.Base64

/**
 * Throwaway TLS identities for EndpointCertificateTest, as Base64 PKCS12
 * key stores (password "recaptest", alias "s", EC P-256, valid for 100
 * years). Kept as constants rather than files so there is nothing binary in
 * the repository. Made with keytool:
 *
 * ```
 * K="keytool -storetype PKCS12 -storepass recaptest -keypass recaptest"
 * G="-keyalg EC -groupname secp256r1 -sigalg SHA256withECDSA -validity 36500"
 * $K -genkeypair -alias s $G -dname "CN=recap-test-a" -ext "san=ip:127.0.0.1,dns:localhost" -keystore a.p12
 * $K -genkeypair -alias s $G -dname "CN=recap-test-b" -ext "san=ip:127.0.0.1,dns:localhost" -keystore b.p12
 * cp a.p12 a2.p12; $K -selfcert -alias s -ext "san=ip:127.0.0.1,dns:localhost" -validity 36000 -keystore a2.p12
 * $K -genkeypair -alias s $G -dname "CN=recap-test-noname" -ext "san=dns:other.invalid" -keystore noname.p12
 * $K -genkeypair -alias s $G -dname "CN=recap-test-nosan" -keystore nosan.p12
 * $K -genkeypair -alias ca $G -dname "CN=recap-test-root" -ext "bc:c=ca:true" -ext "ku:c=keyCertSign,cRLSign" -keystore ca.p12
 * $K -genkeypair -alias s $G -dname "CN=recap-test-leaf" -keystore leaf.p12
 * $K -certreq -alias s -keystore leaf.p12 -file leaf.csr
 * $K -gencert -alias ca -keystore ca.p12 -infile leaf.csr -outfile leaf.crt -rfc -validity 36500 -ext "san=ip:127.0.0.1,dns:localhost" -ext "eku=serverAuth"
 * $K -exportcert -alias ca -keystore ca.p12 -file ca.crt -rfc; cat leaf.crt ca.crt > chain.crt
 * $K -importcert -alias ca -file ca.crt -keystore leaf.p12 -noprompt
 * $K -importcert -alias s -file chain.crt -keystore leaf.p12 -noprompt
 * $K -delete -alias ca -keystore leaf.p12
 * ```
 */
object TlsFixtures {

    const val PASSWORD = "recaptest"
    const val ALIAS = "s"

    /** The key store in [base64]. */
    fun keyStore(base64: String): KeyStore {
        val store = KeyStore.getInstance("PKCS12")
        store.load(Base64.getMimeDecoder().decode(base64).inputStream(), PASSWORD.toCharArray())
        return store
    }

    /** The certificate chain of the key entry in [base64], server first. */
    fun chain(base64: String): List<X509Certificate> =
        keyStore(base64).getCertificateChain(ALIAS).map { it as X509Certificate }

    val A: X509Certificate get() = chain(A_P12)[0]
    val B: X509Certificate get() = chain(B_P12)[0]
    val A2: X509Certificate get() = chain(A2_P12)[0]
    val NONAME: X509Certificate get() = chain(NONAME_P12)[0]
    val NOSAN: X509Certificate get() = chain(NOSAN_P12)[0]
    val LEAF: X509Certificate get() = chain(LEAF_P12)[0]

    /** The authority that issued [LEAF]. */
    val ROOT: X509Certificate get() = chain(LEAF_P12)[1]

    /** Self-signed, CN=recap-test-a, names 127.0.0.1 and localhost. */
    const val A_P12 = """
        MIIEBgIBAzCCA7AGCSqGSIb3DQEHAaCCA6EEggOdMIIDmTCCASAGCSqGSIb3DQEHAaCCAREEggEN
        MIIBCTCCAQUGCyqGSIb3DQEMCgECoIG9MIG6MGYGCSqGSIb3DQEFDTBZMDgGCSqGSIb3DQEFDDAr
        BBRSzXbZKlqHMU7MbQQU6GojvM+kwwICJxACASAwDAYIKoZIhvcNAgkFADAdBglghkgBZQMEASoE
        EFixOu1BDisDnWtM036rP14EUN3+y7O5QVCfEYoxTqmY3lY8khefxvzAPUI4QpJzgNW4oNoeSFBv
        MrB5+6qpXNsmKD5LVDP7CoHRD54DcH5lbGyTahgJOxHfgfU7/i9DaUUqMTYwEQYJKoZIhvcNAQkU
        MQQeAgBzMCEGCSqGSIb3DQEJFTEUBBJUaW1lIDE3OTY0MTU2NDc4MjcwggJxBgkqhkiG9w0BBwag
        ggJiMIICXgIBADCCAlcGCSqGSIb3DQEHATBmBgkqhkiG9w0BBQ0wWTA4BgkqhkiG9w0BBQwwKwQU
        LUZDTJc/w9BTOw9FNQT4J5oATvoCAicQAgEgMAwGCCqGSIb3DQIJBQAwHQYJYIZIAWUDBAEqBBDQ
        JRkoBMxufAHmcBj50gP8gIIB4MeTmKNwdloUzy8+fek8zvOhSU8pXy6JbQFHV/E4ihqD6Ur5lHRZ
        WhMNtQY3sOsRqFf/M0Pb6fJHiKpeG3lycvAV17ZeAwEEWj02NEmhBo6GHyAILpGTWWfzGKfp4wjE
        lnCg+zGxoCtAURQXV17zvOqkU1LYxT2nbNz+61ucpPDOjwF8nA9KM2CavRH4izoKJ/P8vYf3bK+0
        SWava7s2T4MOnOVmfkAddM4VkYCCQ9aH9/nKbssgmedCTIMZYS0YdnAtprKjkPpzgkTl1hOCWjLP
        eEhdcjAFGaIodgYgUAMsgqnUX9mQT3bbGxcauq+RODsp7pFg3R+ZS64vcAoTeOxxaFwjWWNsNCK7
        HhKV3ByqrLtRCQ6Gn5xla1bO45+mNUVUgiFTUmJUrCaMn80iWmbLf4oLOiS/n4xKh+7PCN2uo0nK
        fbZMWQkD+FdLBDB7bmdV81AXwqD4LuMthpMsEUe7+IpVZ8Cb3ECpNXzOaX1+7+LKGjeXk2gjUxDy
        2+uQ5yRbrOR5sEuzMfpuefhVLDaOGjtt+S16knbmRehOqL365arpTNGg7xbYSsfvjEmx4HuiXJeN
        BY71IWqjvvxIsPZw8j04jjcLYeIXaArbtD+roeB2vJ5+XctV/BxAOACWFjBNMDEwDQYJYIZIAWUD
        BAIBBQAEIDzLPSeaP5h9AzEbFTTrvDAsl1+eGxcbq2cMw5Xvk8CpBBQqk4y3sYTRE0x7G4Q36Spb
        jpgFUQICJxA=
    """

    /** Self-signed, CN=recap-test-b, names 127.0.0.1 and localhost: another server. */
    const val B_P12 = """
        MIIEBgIBAzCCA7AGCSqGSIb3DQEHAaCCA6EEggOdMIIDmTCCASAGCSqGSIb3DQEHAaCCAREEggEN
        MIIBCTCCAQUGCyqGSIb3DQEMCgECoIG9MIG6MGYGCSqGSIb3DQEFDTBZMDgGCSqGSIb3DQEFDDAr
        BBSKNbuGnwxW3jL+hNQBhmbU5N+S9gICJxACASAwDAYIKoZIhvcNAgkFADAdBglghkgBZQMEASoE
        EKg/JarFUHYV6S6TmTmZQKYEUGPMGzUrWUgWSSvRdbTYXYJcNcn86Swi25Q4jlOpHGQv3JRx2K4H
        PSdu0PZTeOKZccPMUushF9YfblWcDi+JbH3MRlznSgqtvyMJxYCL5pbxMTYwEQYJKoZIhvcNAQkU
        MQQeAgBzMCEGCSqGSIb3DQEJFTEUBBJUaW1lIDE3OTY0MTU2NDgxNTQwggJxBgkqhkiG9w0BBwag
        ggJiMIICXgIBADCCAlcGCSqGSIb3DQEHATBmBgkqhkiG9w0BBQ0wWTA4BgkqhkiG9w0BBQwwKwQU
        DpOQ/r+uOLcXIVcZ0LKsK1UtHCgCAicQAgEgMAwGCCqGSIb3DQIJBQAwHQYJYIZIAWUDBAEqBBBk
        Df9eQxh6SAI1Z42weyoXgIIB4AasjAA5g4fsZ1chsAHa/FVbqrRJM6bFK3tANYQ4yYM37I+ZsLhn
        2soIupG0to3mnGPRnSR6rD+BlaZyDlzwUCMwNiBlgMs5ioIbR/SHp4n/YzOFmJn0LZ0jt68vmkEv
        stjrc8JPVGNNTNdpZrfXoogPvlJCcxQR8mAsb5MKxg+6x7UM9AtMYwhj7sVq9XHW7I4nIA87F0Ht
        gtomcN5OT8YrwNq7yXouVJDBNwcMBI/DVcpt9hXxrje2r0IJ6E5y0VyVIR0SvqkzrKlQmDemoCLE
        wD1jfj6wyzsc8D6I6sG2zJWe37QAhgSbtD71c7+G1i71EVErQ9PfjQMQZekOZMbq3CcVnSfWhV1J
        qm7iq9ahXkpTc0zs0EUwii/WjpTSEi+s3sxxeHbpPWD0pvvxDgRany2sbHzgKmUq9dPgvFeuFsiL
        3wW4nVhskoUUwCIDAhERriSei+4XyA6ZaCB2EjktmQxUB/DFibb/sWpwA6Zdt46tIArf6FeosVBu
        OvkTvhh0igh7C+4/IpbIjUbIwUlHro1eE3QBl3i0F8vve6hcCk4esgUzF+hA8fDrp3+Z9cKv6+hk
        sgvwha79VVew7AtRPJL/VAZUD8Gic0Vg5G5qbauq3VaTAjzw3K6u0D+DUTBNMDEwDQYJYIZIAWUD
        BAIBBQAEIDSWfOTnCcemU6XuKEB9NJ59kHDlJuVK0r0FUeyla8EKBBQ3/BuVVPYy36fm9PALs1UZ
        wPX0tAICJxA=
    """

    /** A new certificate with a's name and key. */
    const val A2_P12 = """
        MIIEBgIBAzCCA7AGCSqGSIb3DQEHAaCCA6EEggOdMIIDmTCCASAGCSqGSIb3DQEHAaCCAREEggEN
        MIIBCTCCAQUGCyqGSIb3DQEMCgECoIG9MIG6MGYGCSqGSIb3DQEFDTBZMDgGCSqGSIb3DQEFDDAr
        BBR2V5L8XYHsWulrlCCQ11MJkmjbQAICJxACASAwDAYIKoZIhvcNAgkFADAdBglghkgBZQMEASoE
        EKsoOp3dnPcFdmcABwSohEoEUPkiIDJL5Boi4e8Co3kHSAayA9KVCcicQaJjohZQNgBKfRn9TieE
        nW8NMLICf7h8LRoOS7YA9WHviL1o5vMvlCW4+qMpBcP3Qgm/TQ7R/tI0MTYwEQYJKoZIhvcNAQkU
        MQQeAgBzMCEGCSqGSIb3DQEJFTEUBBJUaW1lIDE3OTY0MTU2NDg1MzgwggJxBgkqhkiG9w0BBwag
        ggJiMIICXgIBADCCAlcGCSqGSIb3DQEHATBmBgkqhkiG9w0BBQ0wWTA4BgkqhkiG9w0BBQwwKwQU
        WQmQY9oA5cM9OkDvvHiWuHeFysMCAicQAgEgMAwGCCqGSIb3DQIJBQAwHQYJYIZIAWUDBAEqBBDo
        9AcKeZ9KJfaxhjRbi9ARgIIB4N7Ut/BdOfrxIv5zfEkXfvFml7T2lzn6e4M5QYkD0P8P/Mh8/Jw2
        1rdUdJME2faWfMkN7RIcGtp4bUj9nT+3xcLEfyfA2630TdPJ4Xwoi4z9W31P5jIR+7ShvM2oZ5UU
        FYfd93kYU9nuQrQVyRJtGvw5MoMzGtA7N0xBMeCvQBb7UX0OoaSFbg0VYKRaF662UrNjMltdiSe1
        5lUb8K/xFT9TaqssWR5pzBEL4XP0woBvjYUESzXgiyoVh3Ju5Af5IlUH3Z+ZL5/rmsE63+V6vgIn
        ZOOcfbFbwYFR40hP2BPGio0dmtracU0apoXQS/HS3pWcblS28Ms/7//K17hTfXlpgIMv3wctnsSc
        JI04BszcEnVqMa3vVQDtrbc+IP9hjlumfMK02DdG50aO38gzLYzrZt2Udq+i7vfSb1bQEX6NZke1
        7EGaIBsdmGnSZtlYk0j/MrCm+JovyKixsJzc/v5Eex/43irAx9/eCSZ0mFT4Ubwm1unqD6VSfb2m
        JBIPO3yc2JUYqxSvGVcrPA6r8VkbaIsQWqy9tPmjZKyYmxF82kw09vexxuE34bKIeR0eLeH5uir1
        en+Z+bjmZvlrVF+2rwULVmTNAN0rh9P/0Dvz8WY10syegHDnbrs3Xg08tzBNMDEwDQYJYIZIAWUD
        BAIBBQAEIO0MLFvKe3UJMCr5scqd3GjgfaFoUoQWnwGPgRABOfhLBBTvmvF+/1TkVNAZbZr4WNKH
        swyFuQICJxA=
    """

    /** Self-signed, names only other.invalid. */
    const val NONAME_P12 = """
        MIIEBgIBAzCCA7AGCSqGSIb3DQEHAaCCA6EEggOdMIIDmTCCASAGCSqGSIb3DQEHAaCCAREEggEN
        MIIBCTCCAQUGCyqGSIb3DQEMCgECoIG9MIG6MGYGCSqGSIb3DQEFDTBZMDgGCSqGSIb3DQEFDDAr
        BBSnoApEg3/fJIvW/xLjXnnuuMbaXwICJxACASAwDAYIKoZIhvcNAgkFADAdBglghkgBZQMEASoE
        EODDhKv1PXrCuBaFsUDsW8MEUN5uilz7KioQhkDFrdcpwKjK4npaE4Ah3m0ZrMgaAl7r6l6ZqtaL
        bVXQLObdF29LUf3FJSOBLPMHsw/BMF//tejpq9OCbEJStLr3a/XV9rg+MTYwEQYJKoZIhvcNAQkU
        MQQeAgBzMCEGCSqGSIb3DQEJFTEUBBJUaW1lIDE3OTY0MTU2NDg3ODkwggJxBgkqhkiG9w0BBwag
        ggJiMIICXgIBADCCAlcGCSqGSIb3DQEHATBmBgkqhkiG9w0BBQ0wWTA4BgkqhkiG9w0BBQwwKwQU
        0OyEVBjx6rvb9Ss3Uo+rsn649Z8CAicQAgEgMAwGCCqGSIb3DQIJBQAwHQYJYIZIAWUDBAEqBBAk
        vkW0/cevmsBXNMUsMF9mgIIB4J/ZaQq7eycPceNDKQ9Epsl6/iqc+Yxqm0alRrbg4VERruFHKW3P
        oF0GP8Gun+oHTwvQwkYwoGS3Tv/I9kCJuxywv6wqyfCU4JA6+enmwd2XZFR1oeqhym1ckQzXSD0E
        JHw+8rWRie+0L4L6SXfAQrDfQLrxn+MWRPQWZSESRrc0gh6NcnvOY3/milrHQ0xOUv0e1nhMU50/
        88/vK/isDG5qWkssCp76oAiPnSUZgKkh7isA0CXVdEtpqtlnOEwVLUZGKqu4h2IEIITxrWSoy9RO
        Mqpda5DfoHRSxgfxzkv6vdvKTdLDseW0lRguqDlzQHDVEcLvhSj5PyfmIG9c7CJ6fvZC9t7m9qGg
        vx3NUZkSZpiZ6vwrsIgEjGxbmDq5XzCJl82lvhC6Q4Gnlf3sr93hErFVt8FKNHhtH884c7CGYEqr
        4t4fza8lP43VM986xV29JBmIyg0aQQFuI59YDgYlPfeyv0pJe1NFGnHzBXkzwdu6R3bHbUCz19aJ
        fNocEN2cJJA1DPma9VTGWZc+a9o4flF30jn69M0bkfEvSFmrcJnuJvTcPUf1A+IAGH8J62suBR8Z
        PGFGGagRrfAsULaZUKcIODcq9u0zA979LtCCpHBbeGmNnui7ivJUvBBb+DBNMDEwDQYJYIZIAWUD
        BAIBBQAEIGWWKky1p11n6E9iaewGQek6QAl1lyQX9lQn58aDKohVBBQN5946PTwffY0Ic9HCm+Tk
        Z+47KwICJxA=
    """

    /** Self-signed, common name only, no subject alternative names. */
    const val NOSAN_P12 = """
        MIID5gIBAzCCA5AGCSqGSIb3DQEHAaCCA4EEggN9MIIDeTCCASAGCSqGSIb3DQEHAaCCAREEggEN
        MIIBCTCCAQUGCyqGSIb3DQEMCgECoIG9MIG6MGYGCSqGSIb3DQEFDTBZMDgGCSqGSIb3DQEFDDAr
        BBR7C7QuZ+7aBM7tzR9RobWqRhGdYAICJxACASAwDAYIKoZIhvcNAgkFADAdBglghkgBZQMEASoE
        EPohk9ag/A4fMy5ibu07lmQEUK37FXhZMgz4zpjQWHX9c6AsFZJg8aoRy64BXrfmXCJMYGgCpNbl
        XRgOASJqZDqqVUm+bAH+AOW7iAAt5L3HT0C725z14wgBe6AijpXLYtNBMTYwEQYJKoZIhvcNAQkU
        MQQeAgBzMCEGCSqGSIb3DQEJFTEUBBJUaW1lIDE3OTY0MTU2NDkwODgwggJRBgkqhkiG9w0BBwag
        ggJCMIICPgIBADCCAjcGCSqGSIb3DQEHATBmBgkqhkiG9w0BBQ0wWTA4BgkqhkiG9w0BBQwwKwQU
        mdnuszm82PKLnrrYbKiVroGVc1UCAicQAgEgMAwGCCqGSIb3DQIJBQAwHQYJYIZIAWUDBAEqBBCD
        Q/G4deau8Xtu61my2oUcgIIBwDRxhZwbS5ZPC54Seul0FKICsp4dNoBkoKfWEKK+fyGJQmLLO8FM
        b9EohEVVtkT34E89y50vVrK/NIPAsQJzsRVDIGsOsBEQG5GvZtB2EeS0Z4N+S277XJ5NHTf6bjmc
        VQwTl0M8dm7ZwBJAOsJNB7Rho7yr7PT6s/0YCigvKb8aMKAkipAV0TOwKsSn0Hgn632Y35iaSmrX
        w5Y88TC1PJZCT7nxOdu2xtf/Aqbwe95VL+yARNWRUtKBII0dnvGgQ5McpPA6WqnQ8j9vrMWE/2HG
        Dqa9SG34Iy4QpHVqFx5KU/em0dB0zyXzftL+R5FoEKXv+S1M2ZRVvOa3yK1qJkQEpZxO/IQP9Oro
        fXFO2/tgO3Wt47FtUgzOUMIZxV89krqinbldynEZ5RigFP4LLxXfPYBHoOu+VDX8GGuEsRatB+7z
        WXT7jmkxJYWo3a1TInP18N2AayQY5FnIRlT59qApHLT76lOB6uohy43HiUulJ/bhoGIXFgxKvvfw
        F5qK9lAMJFFt32iihZyB1AwFjRk868sKTCPdoeVfL14QcSn/SaM61im+Gn6+ardx4NUqrf7YCfr4
        zA0JBozf+if2sdcwTTAxMA0GCWCGSAFlAwQCAQUABCBW5+xvEqbZtBMjs2uroMRuNOB+NaDEJ/gq
        KST+/q9vhwQULVu5RYucEgDpeRk252S2q6VRo0ICAicQ
    """

    /** Issued by CN=recap-test-root (a CA), names 127.0.0.1 and localhost; the key entry holds the chain [leaf, root]. */
    const val LEAF_P12 = """
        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
        SMP4IZXSZyhwcFqntfrHfs/tvAICJxA=
    """
}
