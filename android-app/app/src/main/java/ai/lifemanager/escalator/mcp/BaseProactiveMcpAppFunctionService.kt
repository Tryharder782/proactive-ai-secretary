package ai.lifemanager.escalator.mcp

import ai.lifemanager.escalator.net.AndroidVoiceTurnClient
import ai.lifemanager.escalator.net.dto.IdeaCreateRequest
import ai.lifemanager.escalator.net.dto.TriggerSource
import ai.lifemanager.escalator.net.userMessage
import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import androidx.appfunctions.AppFunctionInvalidArgumentException
import java.time.OffsetDateTime
import java.util.UUID

// =============================================================================
// 3. PATH B: ANDROID 17 NATIVE MCP & APPFUNCTIONS INTEGRATION
//    Exposes on-device MCP tools to the Android 17 OS System Agent
// =============================================================================

@RequiresApi(36)
@AppFunctionServiceEntryPoint(
    serviceName = "ProactiveMcpAppFunctionService",
    appFunctionXmlFileName = "proactive_app_functions"
)
abstract class BaseProactiveMcpAppFunctionService : AppFunctionService() {

    private val backendRestClient get() = AppFunctionClientProvider.createClient()

    /**
     * Answers an ordinary question through Flash, with fresh sourced weather for an explicit city.
     * @param question Complete question, including city/country and today/tomorrow for weather; up to 2000 characters.
     * @return Russian answer or an explicit failure; actions are forwarded to the ordinary task dispatcher.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun answer_question(question: String): String {
        nonblank(question, "Вопрос")
        if (question.length > 2000) invalid("Вопрос должен быть не длиннее 2000 символов.")
        return when (val response = backendRestClient.answerQuestion(question)) {
            is ai.lifemanager.escalator.net.BackendResult.Failure -> response.message
            is ai.lifemanager.escalator.net.BackendResult.Success -> {
                if (response.value.route == "answer") response.value.answer
                else AndroidVoiceTurnClient.send(applicationContext, backendRestClient, question,
                    TriggerSource.POWER_BUTTON).userMessage()
            }
        }
    }

    /**
     * Cancels the exact app-owned timer; does not dismiss study reminders or external Clock alarms.
     * @param taskId Timer UUID returned by the assistant when the countdown was created.
     * @return Russian result based on server acknowledgement and actual local signal cleanup.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun cancel_timer(taskId: String): String {
        try { require(UUID.fromString(taskId).toString() == taskId) }
        catch (_: IllegalArgumentException) { invalid("Некорректный идентификатор таймера.") }
        val result = backendRestClient.stopTimer(taskId)
        if (result is ai.lifemanager.escalator.net.BackendResult.Failure) return result.message
        require(result is ai.lifemanager.escalator.net.BackendResult.Success)
        return try {
            check(ai.lifemanager.escalator.escalation.EscalationAlarmScheduler.applyTimerCancellation(applicationContext, taskId))
            "Таймер остановлен на сервере и на этом телефоне."
        } catch (error: kotlinx.coroutines.CancellationException) { throw error }
        catch (_: Exception) { "Сервер обработал отмену, но остановка сигнала на телефоне не подтверждена." }
    }

    /**
     * Starts an ordinary countdown owned by this app, without a study sprint or external Clock.
     * @param seconds Exact countdown seconds, 1-14400.
     * @param title Timer label; omit or pass null for a default label.
     * @return Russian confirmation based on the actual local alarm result, or an explicit failure.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun start_timer(seconds: Int, title: String? = null): String {
        if (seconds !in 1..14400) invalid("Таймер должен быть от 1 секунды до 4 часов.")
        val label = title ?: "Таймер"
        nonblank(label, "Название таймера")
        val response = AndroidVoiceTurnClient.send(
            context = applicationContext,
            client = backendRestClient,
            transcript = "Запусти обычный таймер '$label' ровно на $seconds секунд.",
            triggerSource = TriggerSource.POWER_BUTTON
        )
        return response.userMessage()
    }

    /**
     * Schedules a smart task or exam sprint with Pareto 20/80 filtering and Escalation Engine.
     * @param title Concise task title.
     * @param category One of study_exam, study_routine, life or project.
     * @param scheduledAtIso ISO-8601 scheduled time including a UTC offset.
     * @param durationMin Planned minutes, 5-240; omit or pass null for 45 minutes.
     * @return Russian backend confirmation or failure message, including local alarm warnings.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun schedule_smart_task(
        title: String,
        category: String,
        scheduledAtIso: String,
        durationMin: Int? = null
    ): String {
        nonblank(title, "Название задачи")
        if (category !in setOf("study_exam", "study_routine", "life", "project")) invalid("Неизвестная категория задачи.")
        timestamp(scheduledAtIso)
        val minutes = durationMin ?: 45
        if (minutes !in 5..240) invalid("Длительность должна быть от 5 до 240 минут.")
        val voicePrompt = "Поставь задачу '$title' (категория $category) на $scheduledAtIso длительностью $minutes мин."
        val response = AndroidVoiceTurnClient.send(
            context = applicationContext,
            client = backendRestClient,
            transcript = voicePrompt,
            triggerSource = TriggerSource.POWER_BUTTON
        )
        return response.userMessage()
    }

    /**
     * Checks schedule availability, protects sleep hours, estimates duration, and suggests free slots.
     * @param title Planned task title for duration estimation.
     * @param category One of study_exam, study_routine, life or project.
     * @param preferredStartIso Optional ISO-8601 candidate time to check.
     * @return Russian schedule recommendation or conflict summary.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun plan_schedule(
        title: String,
        category: String? = null,
        preferredStartIso: String? = null
    ): String {
        nonblank(title, "Название задачи")
        val resolvedCategory = category?.trim()?.ifEmpty { null } ?: "project"
        if (resolvedCategory !in setOf("study_exam", "study_routine", "life", "project")) {
            invalid("Неизвестная категория задачи.")
        }
        preferredStartIso?.let { timestamp(it) }
        val timeHint = preferredStartIso?.let { " на $it" } ?: ""
        val response = AndroidVoiceTurnClient.send(
            context = applicationContext,
            client = backendRestClient,
            transcript = "Подбери свободный слот и оцени длительность для '$title' ($resolvedCategory)$timeHint через plan_schedule.",
            triggerSource = TriggerSource.POWER_BUTTON
        )
        return response.userMessage()
    }

    /**
     * Reschedules an active task either as a clean calendar shift or procrastination negotiation.
     * @param freeformVoiceExcuse User request identifying the task and explaining the requested change.
     * @return Russian backend confirmation or failure message; an error does not confirm a reschedule.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun reschedule_freeform(
        freeformVoiceExcuse: String
    ): String {
        nonblank(freeformVoiceExcuse, "Причина переноса")
        val response = AndroidVoiceTurnClient.send(
            context = applicationContext,
            client = backendRestClient,
            transcript = freeformVoiceExcuse,
            triggerSource = TriggerSource.ALARM_NEGOTIATION
        )
        return response.userMessage()
    }

    /**
     * Delegates routine homework to the background AI worker so the user only spends 5 minutes reviewing.
     * @param subject School subject.
     * @param assignmentDetails Assignment requirements and source information.
     * @param readyByIso Draft deadline in ISO-8601 format including a UTC offset.
     * @return Russian backend confirmation or failure message; a confirmed draft request is not a finished draft.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun delegate_homework(
        subject: String,
        assignmentDetails: String,
        readyByIso: String
    ): String {
        nonblank(subject, "Предмет")
        nonblank(assignmentDetails, "Условие задания")
        timestamp(readyByIso)
        val voicePrompt = "Сделай в фоне домашку по предмету '$subject': $assignmentDetails. К $readyByIso должен быть черновик."
        val response = AndroidVoiceTurnClient.send(
            context = applicationContext,
            client = backendRestClient,
            transcript = voicePrompt,
            triggerSource = TriggerSource.POWER_BUTTON
        )
        return response.userMessage()
    }

    /**
     * Spawns an isolated zero-context study subagent for live exam preparation.
     * @param taskId UUID of an existing study_exam task.
     * @param topic Exam preparation topic.
     * @param timeLimitMin Sprint minutes, 10-90; omit or pass null for 45 minutes.
     * @return Russian backend confirmation or failure message; recovery of the study UI is a separate workflow.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun start_exam_prep(
        taskId: String,
        topic: String,
        timeLimitMin: Int? = null
    ): String {
        try { UUID.fromString(taskId) } catch (_: IllegalArgumentException) { invalid("Некорректный идентификатор задачи.") }
        nonblank(topic, "Тема подготовки")
        val minutes = timeLimitMin ?: 45
        if (minutes !in 10..90) invalid("Учебный спринт должен длиться от 10 до 90 минут.")
        val voicePrompt = "Запускай спринт подготовки к экзамену по теме '$topic' (task_id=$taskId) на $minutes минут."
        val response = AndroidVoiceTurnClient.send(
            context = applicationContext,
            client = backendRestClient,
            transcript = voicePrompt,
            triggerSource = TriggerSource.POWER_BUTTON
        )
        return response.userMessage()
    }

    /**
     * Updates the owner's saved profile, schedule anchors, sleep hours, routine durations, or tone preferences.
     * @param preferenceUpdate Natural-language preference or schedule adjustment to save in the owner's profile.
     * @return Russian confirmation or failure message.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun update_persona_profile(preferenceUpdate: String): String {
        nonblank(preferenceUpdate, "Настройка профиля")
        val response = AndroidVoiceTurnClient.send(
            context = applicationContext,
            client = backendRestClient,
            transcript = "Обнови мой профиль и настройки расписания: $preferenceUpdate",
            triggerSource = TriggerSource.POWER_BUTTON
        )
        return response.userMessage()
    }

    /**
     * Marks a non-timer task completed and optionally records actual minutes spent for estimation.
     * @param taskId Task UUID.
     * @param actualDurationMin Optional actual minutes spent (1-480).
     * @param completionNote Optional brief completion summary or note.
     * @return Russian confirmation or failure message.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun complete_task(
        taskId: String,
        actualDurationMin: Int? = null,
        completionNote: String? = null
    ): String {
        try { require(UUID.fromString(taskId).toString() == taskId) }
        catch (_: IllegalArgumentException) { invalid("Некорректный идентификатор задачи.") }
        if (actualDurationMin != null && actualDurationMin !in 1..480) {
            invalid("Фактическая длительность должна быть от 1 до 480 минут.")
        }
        return when (val res = backendRestClient.completeTask(taskId, actualDurationMin, completionNote)) {
            is ai.lifemanager.escalator.net.BackendResult.Success -> "Задача «${res.value.title}» отмечена выполненной."
            is ai.lifemanager.escalator.net.BackendResult.Failure -> res.message
        }
    }

    /**
     * Updates a non-timer task's title, time, duration, category, escalation, or recurrence rule.
     * @param taskId Task UUID.
     * @param changeSummary Natural-language changes to apply to the task.
     * @return Russian confirmation or failure message.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun update_task(taskId: String, changeSummary: String): String {
        try { require(UUID.fromString(taskId).toString() == taskId) }
        catch (_: IllegalArgumentException) { invalid("Некорректный идентификатор задачи.") }
        nonblank(changeSummary, "Изменения задачи")
        val response = AndroidVoiceTurnClient.send(
            context = applicationContext,
            client = backendRestClient,
            transcript = "Обнови параметры задачи (task_id=$taskId): $changeSummary",
            triggerSource = TriggerSource.POWER_BUTTON
        )
        return response.userMessage()
    }

    /**
     * Cancels an active non-timer task cleanly; use cancel_timer for countdowns.
     * @param taskId Task UUID.
     * @param reason Optional cancellation reason.
     * @return Russian confirmation or failure message.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun cancel_task(taskId: String, reason: String? = null): String {
        try { require(UUID.fromString(taskId).toString() == taskId) }
        catch (_: IllegalArgumentException) { invalid("Некорректный идентификатор задачи.") }
        return when (val res = backendRestClient.cancelTask(taskId, reason)) {
            is ai.lifemanager.escalator.net.BackendResult.Success -> "Задача «${res.value.title}» отменена."
            is ai.lifemanager.escalator.net.BackendResult.Failure -> res.message
        }
    }

    /**
     * Saves a freeform idea or thought to the owner's Ideas inbox without scheduling a task.
     * @param title Concise idea title, up to 200 characters.
     * @param body Optional details or notes for the idea.
     * @param tag Optional category tag such as Проект, Учёба, or Контент.
     * @return Russian confirmation or failure message.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun save_idea(title: String, body: String? = null, tag: String? = null): String {
        nonblank(title, "Название идеи")
        val cleanTitle = " ".let { title.trim().replace(Regex("\\s+"), it) }
        if (cleanTitle.length > 200) invalid("Название идеи должно быть не длиннее 200 символов.")
        val cleanTag = tag?.trim()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotEmpty() }
        if (cleanTag != null && cleanTag.length > 64) invalid("Тег должен быть не длиннее 64 символов.")
        val request = IdeaCreateRequest(
            title = cleanTitle,
            body = body?.trim().orEmpty(),
            tag = cleanTag
        )
        return when (val res = backendRestClient.createIdea(request)) {
            is ai.lifemanager.escalator.net.BackendResult.Success -> "Идея «${res.value.title}» сохранена."
            is ai.lifemanager.escalator.net.BackendResult.Failure -> res.message
        }
    }

    /**
     * Evaluates free schedule windows against walking times and JR Sakaori-Kofu train departures.
     * @param destination Destination place or address (e.g. Kofu City Hall).
     * @param origin Optional origin alias or place; omit to use default home or previous task location.
     * @param errandDurationMin Optional expected minutes at destination (5-240, default 30).
     * @param dateIso Optional YYYY-MM-DD local date; omit for today.
     * @return Russian commute recommendation with departure time, trains, and route notes.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun plan_commute(
        destination: String,
        origin: String? = null,
        errandDurationMin: Int? = null,
        dateIso: String? = null
    ): String {
        nonblank(destination, "Пункт назначения")
        val duration = errandDurationMin ?: 30
        if (duration !in 5..240) invalid("Время на дело должно быть от 5 до 240 минут.")
        val originPart = origin?.trim()?.takeIf { it.isNotEmpty() }?.let { " от '$it'" } ?: ""
        val datePart = dateIso?.trim()?.takeIf { it.isNotEmpty() }?.let { " на дату $it" } ?: ""
        val response = AndroidVoiceTurnClient.send(
            context = applicationContext,
            client = backendRestClient,
            transcript = "Подбери лучшее время и поезд через plan_commute до '${destination.trim()}'$originPart$datePart (дело займёт $duration мин).",
            triggerSource = TriggerSource.POWER_BUTTON
        )
        return response.userMessage()
    }

    /**
     * Saves, lists, or deletes frequent places ('дом', 'кампус', 'зал') with walk times to JR stations.
     * @param action One of save, list, or delete.
     * @param alias Short place alias (required for save and delete).
     * @param query Address or place name for OpenStreetMap lookup when saving.
     * @param walkToStationMin Optional walking minutes from this place to the nearest station (0-120).
     * @param isDefaultOrigin Whether this place is the owner's default departure point.
     * @return Russian confirmation or list of saved places.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun manage_saved_place(
        action: String,
        alias: String? = null,
        query: String? = null,
        walkToStationMin: Int? = null,
        isDefaultOrigin: Boolean? = null
    ): String {
        val cleanAction = action.trim().lowercase()
        if (cleanAction !in setOf("save", "list", "delete")) {
            invalid("Действие должно быть save, list или delete.")
        }
        if ((cleanAction == "save" || cleanAction == "delete") && alias.isNullOrBlank()) {
            invalid("Укажите короткое имя места (alias).")
        }
        if (walkToStationMin != null && walkToStationMin !in 0..120) {
            invalid("Время пешком до станции должно быть от 0 до 120 минут.")
        }
        val prompt = when (cleanAction) {
            "list" -> "Покажи список моих сохранённых мест через manage_saved_place."
            "delete" -> "Удали сохранённое место '${alias!!.trim()}' через manage_saved_place."
            else -> buildString {
                append("Сохрани место '${alias!!.trim()}' через manage_saved_place")
                query?.trim()?.takeIf { it.isNotEmpty() }?.let { append(" (адрес/запрос: $it)") }
                walkToStationMin?.let { append(", пешком до станции $it мин") }
                if (isDefaultOrigin == true) append(", сделать точкой выезда по умолчанию")
                append(".")
            }
        }
        val response = AndroidVoiceTurnClient.send(
            context = applicationContext,
            client = backendRestClient,
            transcript = prompt,
            triggerSource = TriggerSource.POWER_BUTTON
        )
        return response.userMessage()
    }

    /**
     * Checks Google Maps opening hours, weekday/weekend schedule, and address for a place.
     * @param query Place name or organization to look up.
     * @param near Optional city or neighborhood bias.
     * @return Russian summary of opening hours and address.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun lookup_place_info(query: String, near: String? = null): String {
        nonblank(query, "Название места")
        val nearPart = near?.trim()?.takeIf { it.isNotEmpty() }?.let { " рядом с '$it'" } ?: ""
        val response = AndroidVoiceTurnClient.send(
            context = applicationContext,
            client = backendRestClient,
            transcript = "Проверь часы работы и адрес через lookup_place_info для '${query.trim()}'$nearPart.",
            triggerSource = TriggerSource.POWER_BUTTON
        )
        return response.userMessage()
    }

    /**
     * Searches the live web via Google Search for current hours, special windows, prices, or facts.
     * @param query Concise search query.
     * @return Russian answer grounded in search results.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun search_web(query: String): String {
        nonblank(query, "Поисковый запрос")
        val response = AndroidVoiceTurnClient.send(
            context = applicationContext,
            client = backendRestClient,
            transcript = "Найди актуальную информацию в интернете через search_web: ${query.trim()}",
            triggerSource = TriggerSource.POWER_BUTTON
        )
        return response.userMessage()
    }

    /**
     * Fetches and summarizes text from an explicit public http/https webpage URL.
     * @param url Public http or https webpage URL.
     * @param focus Optional topic keyword to prioritize on the page.
     * @return Russian summary based on the fetched page.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun read_webpage(url: String, focus: String? = null): String {
        nonblank(url, "Ссылка")
        val focusPart = focus?.trim()?.takeIf { it.isNotEmpty() }?.let { " (интересует: $it)" } ?: ""
        val response = AndroidVoiceTurnClient.send(
            context = applicationContext,
            client = backendRestClient,
            transcript = "Прочитай страницу через read_webpage: ${url.trim()}$focusPart",
            triggerSource = TriggerSource.POWER_BUTTON
        )
        return response.userMessage()
    }

    /**
     * Lists scheduled tasks and recurring routines across any date range beyond 36 hours.
     * @param startDateIso Optional start YYYY-MM-DD date.
     * @param endDateIso Optional end YYYY-MM-DD date.
     * @param includeRoutines Whether to include recurring routines (default true).
     * @return Russian summary of planned items in that range.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun list_schedule(
        startDateIso: String? = null,
        endDateIso: String? = null,
        includeRoutines: Boolean? = null
    ): String {
        val rangePart = buildString {
            startDateIso?.trim()?.takeIf { it.isNotEmpty() }?.let { append(" с $it") }
            endDateIso?.trim()?.takeIf { it.isNotEmpty() }?.let { append(" по $it") }
            if (includeRoutines == false) append(" без повторяющихся рутин")
        }
        val response = AndroidVoiceTurnClient.send(
            context = applicationContext,
            client = backendRestClient,
            transcript = "Покажи моё расписание через list_schedule$rangePart.",
            triggerSource = TriggerSource.POWER_BUTTON
        )
        return response.userMessage()
    }

    /**
     * Saves ('save') or searches/lists ('list') thoughts in the owner's Ideas inbox.
     * @param action Either save or list.
     * @param title Idea title when saving.
     * @param body Optional idea details when saving.
     * @param tag Optional category tag.
     * @param query Optional search query when listing.
     * @return Russian confirmation or summary of matching ideas.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun manage_ideas(
        action: String,
        title: String? = null,
        body: String? = null,
        tag: String? = null,
        query: String? = null
    ): String {
        val cleanAction = action.trim().lowercase()
        if (cleanAction !in setOf("save", "list")) invalid("Действие должно быть save или list.")
        if (cleanAction == "save") {
            nonblank(title.orEmpty(), "Название идеи")
            return save_idea(title!!.trim(), body, tag)
        }
        val filterPart = buildString {
            query?.trim()?.takeIf { it.isNotEmpty() }?.let { append(" по запросу '$it'") }
            tag?.trim()?.takeIf { it.isNotEmpty() }?.let { append(" с тегом '$it'") }
        }
        val response = AndroidVoiceTurnClient.send(
            context = applicationContext,
            client = backendRestClient,
            transcript = "Посмотри мои сохранённые идеи через manage_ideas (action=list)$filterPart.",
            triggerSource = TriggerSource.POWER_BUTTON
        )
        return response.userMessage()
    }

    /**
     * Logs expenses/income, queries wallet summary, sets monthly limit, or fixes/deletes entries.
     * @param action One of log, summary, set_limit, update, delete.
     * @param title Short item description when logging or updating.
     * @param amount Monetary amount when logging, setting limit, or updating.
     * @param currency Optional currency code or symbol (e.g. JPY, USD, KGS, RUB).
     * @param category Optional fixed debit/credit category code.
     * @param kind Optional debit (expense) or credit (income).
     * @param period Period for summary: week or month.
     * @return Russian confirmation or concise wallet summary.
     */
    @AppFunctionDeclaration(isEnabled = true, isDescribedByKDoc = true)
    suspend fun manage_finance(
        action: String,
        title: String? = null,
        amount: Double? = null,
        currency: String? = null,
        category: String? = null,
        kind: String? = null,
        period: String? = null
    ): String {
        val cleanAction = action.trim().lowercase()
        if (cleanAction !in setOf("log", "summary", "set_limit", "update", "delete")) {
            invalid("Действие должно быть log, summary, set_limit, update или delete.")
        }
        val details = buildString {
            title?.trim()?.takeIf { it.isNotEmpty() }?.let { append(" название='$it'") }
            amount?.takeIf { it > 0.0 }?.let { append(" сумма=$it") }
            currency?.trim()?.takeIf { it.isNotEmpty() }?.let { append(" валюта='$it'") }
            category?.trim()?.takeIf { it.isNotEmpty() }?.let { append(" категория='$it'") }
            kind?.trim()?.takeIf { it.isNotEmpty() }?.let { append(" тип='$it'") }
            period?.trim()?.takeIf { it.isNotEmpty() }?.let { append(" период='$it'") }
        }
        val response = AndroidVoiceTurnClient.send(
            context = applicationContext,
            client = backendRestClient,
            transcript = "Выполни manage_finance (action=$cleanAction)$details.",
            triggerSource = TriggerSource.POWER_BUTTON
        )
        return response.userMessage()
    }

    private fun nonblank(value: String, field: String) {
        if (value.isBlank()) invalid("$field: значение не должно быть пустым.")
    }

    private fun timestamp(value: String) {
        try { OffsetDateTime.parse(value) } catch (_: java.time.DateTimeException) {
            invalid("Укажите дату и время ISO-8601 с часовым поясом.")
        }
    }

    private fun invalid(message: String): Nothing = throw AppFunctionInvalidArgumentException(message)
}
