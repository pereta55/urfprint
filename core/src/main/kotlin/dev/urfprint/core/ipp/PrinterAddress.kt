package dev.urfprint.core.ipp

/** Where a printer answers, and what it calls itself: enough to tell if two are the same one. */
data class PrinterAddress(
    /** Full IPP URI, e.g. `ipp://192.168.1.39:631/ipp/printer`. */
    val uri: String,
    /** `printer-uuid`, if the printer has one. */
    val uuid: String? = null,
    /** IP address, if [uri] has a host name. */
    val ip: String? = null,
    /** The path was tried out from a list of common ones, and not given by the user or the printer. */
    val guessedPath: Boolean = false,
) {
    /** `host:port` */
    val authority: String get() = uri.substringAfter("://").substringBefore('/')
    val path: String get() = uri.substringAfter("://").substringAfter('/', "")

    /** `ip:port`: one physical printer, or a print server with several queues. */
    val endpoint: String get() = if (ip == null) authority else "$ip:${authority.substringAfterLast(':')}"

    fun withPath(path: String) = copy(uri = "ipp://$authority/$path")

    fun isSamePrinter(other: PrinterAddress): Boolean =
        if (uuid != null && other.uuid != null) uuid == other.uuid
        else endpoint == other.endpoint && (path == other.path || guessedPath || other.guessedPath)
}
