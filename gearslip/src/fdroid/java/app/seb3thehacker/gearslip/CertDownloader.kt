package app.seb3thehacker.gearslip

/** The F-Droid build has no certificate download. Its screens hide the button, so nothing calls [fetch]. */
object CertDownloader {

    class Downloaded(val certificatePem: String, val privateKeyPem: String)

    class Unreachable(message: String, cause: Throwable) : RuntimeException(message, cause)

    fun fetch(): Downloaded = throw UnsupportedOperationException("this build has no certificate download")
}
