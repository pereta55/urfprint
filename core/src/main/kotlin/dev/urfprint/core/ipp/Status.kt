package dev.urfprint.core.ipp

/** Answer to Get-Job-Attributes. */
data class JobStatus(
    val state: State,
    val reasons: List<String>,
    /** Pages printed so far, if the printer counts them. */
    val pagesPrinted: Int?,
) {
    enum class State {
        ACTIVE, STOPPED, CANCELED, ABORTED, COMPLETED,

        /** The printer has already forgotten the job, so it's over. */
        GONE,
    }

    companion object {
        val REQUESTED = listOf("job-id", "job-state", "job-state-reasons", "job-impressions-completed")

        fun from(r: IppResponse, jobId: Int): JobStatus {
            val state = when {
                // The ML-1865W answers for unknown jobs too, with id 0 and state "pending".
                r.int("job-id").let { it != null && it != jobId } -> State.GONE
                else -> when (r.int("job-state")) {
                    6 -> State.STOPPED
                    7 -> State.CANCELED
                    8 -> State.ABORTED
                    9 -> State.COMPLETED
                    null -> State.GONE
                    else -> State.ACTIVE
                }
            }
            return JobStatus(state, reasons(r, "job-state-reasons"), r.int("job-impressions-completed"))
        }
    }
}

/** The state of the printer itself, which explains why a job isn't advancing. */
data class PrinterStatus(
    val state: State,
    /** Without severity: `media-jam-error` is `media-jam`. Warnings and reports are left out. */
    val problems: List<String>,
    val message: String?,
) {
    enum class State { IDLE, PROCESSING, STOPPED }

    companion object {
        val REQUESTED = listOf("printer-state", "printer-state-reasons", "printer-state-message")

        fun from(r: IppResponse) = PrinterStatus(
            state = when (r.int("printer-state")) {
                4 -> State.PROCESSING
                5 -> State.STOPPED
                else -> State.IDLE
            },
            problems = reasons(r, "printer-state-reasons")
                .filterNot { it.endsWith("-warning") || it.endsWith("-report") }
                .map { it.removeSuffix("-error") }.distinct(),
            message = r.first("printer-state-message")?.asString()?.trim()?.ifEmpty { null },
        )
    }
}

private fun reasons(r: IppResponse, name: String) = r.strings(name).filter { it != "none" && it.isNotEmpty() }

private fun IppResponse.int(name: String): Int? = first(name)?.takeIf { it.value.size == 4 }?.asInt()
