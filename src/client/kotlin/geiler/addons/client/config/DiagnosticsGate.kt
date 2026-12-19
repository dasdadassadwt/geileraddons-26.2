package geiler.addons.client.config

/** Decides whether a module's diagnostics may be written: the Logs module must be on and the module's own toggle too. */
object DiagnosticsGate {
    @Volatile
    private var logsOn = false

    @Volatile
    private var moduleOn: (String) -> Boolean = { true }

    @JvmStatic
    fun allows(module: String): Boolean = logsOn && moduleOn(module)

    /** Called by the Logs module; [moduleToggle] answers the per-module toggle by module name. */
    fun update(enabled: Boolean, moduleToggle: (String) -> Boolean) {
        moduleOn = moduleToggle
        logsOn = enabled
    }

    /** Same as [update], callable from the offline checks. */
    @JvmStatic
    fun setForChecks(enabled: Boolean, moduleToggle: java.util.function.Predicate<String>) =
        update(enabled) { moduleToggle.test(it) }
}
