package geiler.addons.client.chat

import geiler.addons.client.utility.JavaStringSemantics
import java.util.Locale
import java.util.UUID

/** One command entry, explicitly either an incoming text reply or a locally invoked server action. */
@ConsistentCopyVisibility
data class ChatReplyEntry private constructor(
    private val idValue: String,
    private val commandValue: String,
    private val modeValue: Mode,
    private val responseValue: String,
    private val actionTemplateValue: String,
    private val folderIdValue: String?,
    private val enabledValue: Boolean,
) {

    enum class Mode { TEXT_REPLY, LOCAL_ACTION }

    fun id(): String = idValue
    fun command(): String = commandValue
    fun mode(): Mode = modeValue
    fun response(): String = responseValue
    fun actionTemplate(): String = actionTemplateValue
    fun folderId(): String? = folderIdValue
    fun enabled(): Boolean = enabledValue

    fun isValid(): Boolean =
        isValid(idValue, commandValue, modeValue, responseValue, actionTemplateValue)

    companion object {
        /** Normalizes every field: trimmed ids and commands, a default mode, and mode-specific text handling. */
        @JvmStatic
        fun of(
            id: String?,
            command: String?,
            mode: Mode?,
            response: String?,
            actionTemplate: String?,
            folderId: String?,
            enabled: Boolean,
        ): ChatReplyEntry {
            val modeValue = normalizeMode(mode)
            return ChatReplyEntry(
                normalizeId(id),
                normalizeCommand(command),
                modeValue,
                normalizeResponse(response, modeValue),
                normalizeActionTemplate(actionTemplate, modeValue),
                normalizeFolderId(folderId),
                enabled,
            )
        }

        /** New entries default to plain replies. */
        @JvmStatic
        fun of(command: String?, response: String?): ChatReplyEntry =
            of(newId(), command, Mode.TEXT_REPLY, response, "", null, true)

        /** Compatibility for the earlier local configuration editor: a supplied template selects action mode. */
        @JvmStatic
        fun of(command: String?, response: String?, actionTemplate: String?): ChatReplyEntry =
            of(newId(), command, modeForActionTemplate(actionTemplate), response, actionTemplate, null, true)

        /** Compatibility for saved text-reply rows. */
        @JvmStatic
        fun of(id: String?, command: String?, response: String?, folderId: String?, enabled: Boolean): ChatReplyEntry =
            of(id, command, Mode.TEXT_REPLY, response, "", folderId, enabled)

        /** Compatibility for callers that passed an action template as the final argument. */
        @JvmStatic
        fun of(
            id: String?,
            command: String?,
            response: String?,
            folderId: String?,
            enabled: Boolean,
            actionTemplate: String?,
        ): ChatReplyEntry =
            of(id, command, modeForActionTemplate(actionTemplate), response, actionTemplate, folderId, enabled)

        @JvmStatic
        fun newId(): String = UUID.randomUUID().toString()

        @JvmStatic
        fun modeForActionTemplate(actionTemplate: String?): ChatReplyEntry.Mode =
            if (actionTemplate == null || JavaStringSemantics.isBlank(actionTemplate)) {
                ChatReplyEntry.Mode.TEXT_REPLY
            } else {
                ChatReplyEntry.Mode.LOCAL_ACTION
            }

        @JvmStatic
        fun normalizeId(id: String?): String =
            if (id == null || JavaStringSemantics.isBlank(id)) newId() else JavaStringSemantics.trim(id)

        @JvmStatic
        fun normalizeCommand(command: String?): String =
            JavaStringSemantics.trimOrNull(command)?.lowercase(Locale.ROOT) ?: ""

        @JvmStatic
        fun normalizeMode(mode: ChatReplyEntry.Mode?): ChatReplyEntry.Mode =
            mode ?: ChatReplyEntry.Mode.TEXT_REPLY

        @JvmStatic
        fun normalizeResponse(response: String?, mode: ChatReplyEntry.Mode?): String {
            if (response == null) return ""
            return if (mode == ChatReplyEntry.Mode.TEXT_REPLY) JavaStringSemantics.trim(response) else response
    }

    @JvmStatic
    fun normalizeActionTemplate(actionTemplate: String?, mode: ChatReplyEntry.Mode?): String {
        if (actionTemplate == null) return ""
        return if (mode == ChatReplyEntry.Mode.LOCAL_ACTION) {
            ChatActionTemplateRules.normalize(actionTemplate)
        } else {
            actionTemplate
        }
    }

    @JvmStatic
    fun normalizeFolderId(folderId: String?): String? =
        if (folderId == null || JavaStringSemantics.isBlank(folderId)) null else JavaStringSemantics.trim(folderId)

    @JvmStatic
    fun isValid(
        id: String?,
        command: String?,
        mode: ChatReplyEntry.Mode?,
        response: String?,
        actionTemplate: String?,
    ): Boolean {
        val idValue = id ?: ""
        val commandValue = command ?: ""
        val modeValue = mode ?: ChatReplyEntry.Mode.TEXT_REPLY
        val responseValue = response ?: ""
        val actionTemplateValue = actionTemplate ?: ""

        val nameValid = !JavaStringSemantics.isBlank(idValue) && idValue.length <= 64 &&
            ChatReplyConfigRules.normalizeCommand(commandValue).isNotEmpty()
        if (!nameValid) return false

        if (modeValue == ChatReplyEntry.Mode.TEXT_REPLY) {
            return !ChatReplyConfigRules.isReservedCommand(commandValue) &&
                actionTemplateValue.length <= ChatActionTemplateRules.MAX_TEMPLATE_LENGTH &&
                ChatReplyConfigRules.validResponse(responseValue)
        }

        return (!ChatReplyConfigRules.isReservedCommand(commandValue) ||
            ChatReplyConfigRules.isPartyTransferName(commandValue)) &&
            responseValue.length <= ChatReplyConfigRules.MAX_RESPONSE_LENGTH &&
            ChatActionTemplateRules.isValid(actionTemplateValue)
    }

    }
}
