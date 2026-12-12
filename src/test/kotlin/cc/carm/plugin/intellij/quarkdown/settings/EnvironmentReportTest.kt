package cc.carm.plugin.intellij.quarkdown.settings

import org.junit.Assert.*
import org.junit.Test

class EnvironmentReportTest {
    @Test fun inspectOnlyKnownDoctorFields() {
        val output = """
            JVM  ✓ found
              path:    C:\jdk
              version: 17.0.19+10

            Chrome (PDF export)  ✓ found
              path:    C:\Quarkdown Files\chrome.exe
              version: Google Chrome 156
        """.trimIndent()
        assertEquals("C:\\Quarkdown Files\\chrome.exe" to "Google Chrome 156", EnvironmentReport.pdfFromDoctor(output))
        assertNull(EnvironmentReport.pdfFromDoctor("Unknown command: env"))
        assertNull(EnvironmentReport.pdfFromDoctor("Chrome (PDF export) not found\nOther\n  path: file"))
        assertEquals("2.8.0-rc1", EnvironmentReport.version("\u001B[33mquarkdown version 2.8.0-rc1\u001B[0m"))
        assertEquals("17.0.19", EnvironmentReport.version("openjdk version \"17.0.19\" 2026"))
    }

    @Test fun respectExplicitPdfBrowserAndHideHomePathsInCopiedReport() {
        assertEquals("C:/App Folder/chrome.exe", EnvironmentReport.chromePath("--chrome-path \"C:/App Folder/chrome.exe\"", "other"))
        assertEquals("bin/chrome", EnvironmentReport.chromePath("--chrome-path=bin/chrome", null))
        assertEquals("other", EnvironmentReport.chromePath("--pretty", "other"))
        val rows = listOf(EnvironmentRow("A", Readiness.READY, "ok", "/user/Ann/project/bin"),
            EnvironmentRow("B", Readiness.READY, "ok", "/user/Ann/tools"),
            EnvironmentRow("C", Readiness.CHECK, "check", "/user/Annette/other"))
        val report = EnvironmentReport.asText(rows, "/user/Ann/project", "/user/Ann")
        assertTrue(report.contains("<project>/bin"))
        assertTrue(report.contains("<home>/tools"))
        assertTrue(report.contains("/user/Annette/other"))
    }
}
