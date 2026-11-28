package geiler.addons.client.module.impl

/** Screenshot Copy without Minecraft types: which saved file is the screenshot that was just taken. */
object ScreenshotCopyRules {
    /** A file's clock may lag the request by a little (coarse file times); older files are never picked. */
    const val SLACK_MS = 2_000L

    /** One file in the screenshots folder: its name and last-modified time. */
    class Entry(val name: String, val modifiedMs: Long)

    /** The newest `.png` written at or after [sinceMs] (minus [SLACK_MS]), or null when none is new enough. */
    @JvmStatic
    fun pick(entries: List<Entry>, sinceMs: Long): Entry? =
        entries.filter { it.name.endsWith(".png", ignoreCase = true) && it.modifiedMs >= sinceMs - SLACK_MS }
            .maxByOrNull { it.modifiedMs }

    /** The PowerShell script that puts [path] on the Windows clipboard as an image (single quotes escaped). */
    @JvmStatic
    fun windowsScript(path: String): String =
        "Add-Type -AssemblyName System.Windows.Forms,System.Drawing\n" +
            "\$i=[System.Drawing.Image]::FromFile('${path.replace("'", "''")}')\n" +
            "[System.Windows.Forms.Clipboard]::SetImage(\$i); \$i.Dispose(); 'OK'"
}
