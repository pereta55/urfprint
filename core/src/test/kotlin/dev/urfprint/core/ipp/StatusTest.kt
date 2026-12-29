package dev.urfprint.core.ipp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StatusTest {

    private fun i(name: String, v: Int, tag: Int = IppTag.INTEGER) =
        IppValue(tag, name, byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte()))
    private fun k(name: String, vararg v: String) = v.map { IppValue(IppTag.KEYWORD, name, it.toByteArray()) }
    private fun response(vararg a: List<IppValue>) = IppResponse(0x0101, 0, 1, a.toList().flatten())

    private fun job(id: Int, state: Int) = JobStatus.from(response(listOf(i("job-id", id), i("job-state", state, IppTag.ENUM))), 12)

    @Test
    fun jobStates() {
        assertEquals(JobStatus.State.ACTIVE, job(12, 3).state)
        assertEquals(JobStatus.State.ACTIVE, job(12, 5).state)
        assertEquals(JobStatus.State.STOPPED, job(12, 6).state)
        assertEquals(JobStatus.State.CANCELED, job(12, 7).state)
        assertEquals(JobStatus.State.ABORTED, job(12, 8).state)
        assertEquals(JobStatus.State.COMPLETED, job(12, 9).state)
    }

    @Test
    fun forgottenJobIsNotPending() {
        // Real answer of an ML-1865W about a job that doesn't exist.
        assertEquals(JobStatus.State.GONE, job(0, 3).state)
        assertEquals(JobStatus.State.GONE, JobStatus.from(response(), 12).state)
    }

    @Test
    fun jobIdIsOptionalInTheAnswer() {
        val s = JobStatus.from(
            response(
                listOf(i("job-state", 5, IppTag.ENUM), i("job-impressions-completed", 2)),
                k("job-state-reasons", "none"),
            ),
            12,
        )
        assertEquals(JobStatus(JobStatus.State.ACTIVE, emptyList(), 2), s)
    }

    @Test
    fun printerProblems() {
        val s = PrinterStatus.from(
            response(
                listOf(i("printer-state", 5, IppTag.ENUM)),
                k("printer-state-reasons", "media-jam-error", "toner-low-report", "marker-waste-full-warning", "cover-open"),
            ),
        )
        assertEquals(PrinterStatus.State.STOPPED, s.state)
        assertEquals(listOf("media-jam", "cover-open"), s.problems)
        assertNull(s.message)
    }
}
