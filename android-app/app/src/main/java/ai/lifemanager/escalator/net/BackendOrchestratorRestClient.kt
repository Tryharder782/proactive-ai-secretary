@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.net

import ai.lifemanager.escalator.assist.AttachedImagePayload
import ai.lifemanager.escalator.config.AppConfig
import ai.lifemanager.escalator.net.dto.AndroidAlarmDirective
import ai.lifemanager.escalator.net.dto.TimerCancellation
import ai.lifemanager.escalator.net.dto.HomeworkReviewResponse
import ai.lifemanager.escalator.net.dto.IdeaCreateRequest
import ai.lifemanager.escalator.net.dto.IdeaDeleteResponse
import ai.lifemanager.escalator.net.dto.IdeaItem
import ai.lifemanager.escalator.net.dto.IdeaUpdateRequest
import ai.lifemanager.escalator.net.dto.IdeasListResponse
import ai.lifemanager.escalator.net.dto.ScheduleBriefingResponse
import ai.lifemanager.escalator.net.dto.StudyMaterialListResponse
import ai.lifemanager.escalator.net.dto.StudyMaterialResponse
import ai.lifemanager.escalator.net.dto.StudyMaterialUpsertRequest
import ai.lifemanager.escalator.net.dto.StudyRecoveryResponse
import ai.lifemanager.escalator.net.dto.SubagentTurnRequest
import ai.lifemanager.escalator.net.dto.SubagentTurnResponse
import ai.lifemanager.escalator.net.dto.TaskLifecycleResponse
import ai.lifemanager.escalator.net.dto.TaskUpdateRequest
import ai.lifemanager.escalator.net.dto.TodayTasksResponse
import ai.lifemanager.escalator.net.dto.SystemStatusResponse
import ai.lifemanager.escalator.net.dto.TriggerSource
import ai.lifemanager.escalator.net.dto.TurnAttachmentRequest
import ai.lifemanager.escalator.net.dto.AppUpdateInfoResponse
import ai.lifemanager.escalator.net.dto.AppUsageDeleteResponse
import ai.lifemanager.escalator.net.dto.AppUsageSummaryResponse
import ai.lifemanager.escalator.net.dto.AppUsageSyncRequest
import ai.lifemanager.escalator.net.dto.AppUsageSyncResponse
import ai.lifemanager.escalator.net.dto.FinanceDeleteResponse
import ai.lifemanager.escalator.net.dto.FinanceOverviewResponse
import ai.lifemanager.escalator.net.dto.FinanceSettingsResponse
import ai.lifemanager.escalator.net.dto.FinanceSettingsUpdateRequest
import ai.lifemanager.escalator.net.dto.FinanceTransactionCreateRequest
import ai.lifemanager.escalator.net.dto.FinanceTransactionItem
import ai.lifemanager.escalator.net.dto.FinanceTransactionUpdateRequest
import ai.lifemanager.escalator.net.dto.UsageAnalyticsSummaryResponse
import ai.lifemanager.escalator.net.dto.UsageHistoryResponse
import ai.lifemanager.escalator.net.dto.UsageTurnsResponse
import ai.lifemanager.escalator.net.dto.VoiceTurnRequest
import ai.lifemanager.escalator.net.dto.VoiceTurnResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import ai.lifemanager.escalator.net.dto.QuestionResponse
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.IOException
import java.io.InterruptedIOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

// =============================================================================
// 4. REST BRIDGE TO FASTAPI ORCHESTRATOR (`/api/v1/orchestrator/voice-turn`)
// =============================================================================

class BackendOrchestratorRestClient(
    private val baseUrl: String,
    private val deviceToken: String,
    private val callFactory: Call.Factory = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        // Mutation requests must never be automatically replayed or redirected.
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
    private val routeProvider: RouterEndpointProvider? = null,
    private val pcConnectTimeoutMs: Long = 2000L
) {
    companion object {
        fun adaptive(deviceToken: String): BackendOrchestratorRestClient =
            BackendOrchestratorRestClient(
                baseUrl = AppConfig.backendBaseUrl,
                deviceToken = deviceToken,
                routeProvider = AdaptiveBackendRouter
            )
    }
    suspend fun answerQuestion(
        question: String,
        imageBase64: String? = null,
        imageMimeType: String? = null,
        attachments: List<TurnAttachmentRequest>? = null
    ): BackendResult<QuestionResponse> {
        val payload = buildJsonObject {
            if (question.isNotBlank()) put("question", question.trim())
            if (imageBase64 != null && imageMimeType != null) {
                put("image_base64", imageBase64)
                put("image_mime_type", imageMimeType)
            }
            if (!attachments.isNullOrEmpty()) {
                put(
                    "attachments",
                    JsonArray(attachments.map { BackendJson.format.encodeToJsonElement(it) })
                )
            }
        }.toString()
        return post("/api/v1/assistant/question", payload) { raw ->
            val reply = BackendJson.format.decodeFromString<QuestionResponse>(raw)
            require(reply.route in setOf("answer", "orchestrator_required") && reply.answer.isNotBlank())
        }
    }

    suspend fun sendVoiceTurn(
        transcript: String,
        triggerSource: TriggerSource,
        previousInteractionId: String? = null,
        imageBase64: String? = null,
        imageMimeType: String? = null,
        attachments: List<TurnAttachmentRequest>? = null,
        synthesizeReplyAudio: Boolean? = null,
        onAlarmDirective: suspend (AndroidAlarmDirective) -> Unit
    ): BackendResult<VoiceTurnResponse> {
        val result = post<VoiceTurnResponse>(
            "/api/v1/orchestrator/voice-turn",
            BackendJson.format.encodeToString(
                VoiceTurnRequest(
                    voiceTranscript = transcript,
                    triggerSource = triggerSource,
                    previousInteractionId = previousInteractionId,
                    imageBase64 = imageBase64,
                    imageMimeType = imageMimeType,
                    attachments = attachments?.takeIf { it.isNotEmpty() },
                    synthesizeReplyAudio = synthesizeReplyAudio
                )
            )
        )
        if (result !is BackendResult.Success) return result
        val directives = result.value.alarmDirectives.ifEmpty { listOfNotNull(result.value.alarmDirective) }
            .associateBy { it.taskId }.values
        if (directives.isEmpty()) return result
        // Automatically arm Android AlarmManager if backend returned an `alarm_directive`.
        // The server has already committed: a local failure must not masquerade as a failed request.
        return withContext(Dispatchers.IO) {
            var failed = false
            for (directive in directives) {
                try { onAlarmDirective(directive) }
                catch (error: CancellationException) { throw error }
                catch (_: Exception) { failed = true }
            }
            if (!failed) result else result.copy(warning = BackendResult.Failure(
                    BackendResult.Kind.LOCAL_ALARM,
                    "Сервер подтвердил действие, но не все сигналы установлены на телефоне. Проверьте разрешение на точные будильники."
                ))
        }
    }

    suspend fun sendStudyTurn(request: SubagentTurnRequest): BackendResult<SubagentTurnResponse> =
        post("/api/v1/subagent/study-turn", BackendJson.format.encodeToString(request)) {
            StudyTurnContract.validate(it, request.finishSprint)
        }

    suspend fun fetchStudySession(taskId: String? = null): BackendResult<StudyRecoveryResponse> {
        val trimmed = taskId?.trim()?.takeIf { it.isNotEmpty() }
        val path = if (trimmed != null) {
            "/api/v1/subagent/study-session/$trimmed"
        } else {
            "/api/v1/subagent/study-session"
        }
        return get(path) { StudyRecoveryContract.validate(it, trimmed) }
    }

    suspend fun uploadStudyMaterial(request: StudyMaterialUpsertRequest): BackendResult<StudyMaterialResponse> =
        post("/api/v1/study-materials", BackendJson.format.encodeToString(request))

    suspend fun fetchStudyMaterials(): BackendResult<StudyMaterialListResponse> =
        get("/api/v1/study-materials")

    suspend fun fetchIdeas(includeArchived: Boolean = true): BackendResult<IdeasListResponse> =
        get("/api/v1/ideas?include_archived=$includeArchived")

    suspend fun createIdea(request: IdeaCreateRequest): BackendResult<IdeaItem> =
        post("/api/v1/ideas", BackendJson.format.encodeToString(request))

    suspend fun updateIdea(ideaId: String, request: IdeaUpdateRequest): BackendResult<IdeaItem> {
        val id = runCatching { java.util.UUID.fromString(ideaId.trim()).toString() }.getOrNull()
            ?: return invalidResponse()
        return patch("/api/v1/ideas/$id", BackendJson.format.encodeToString(request))
    }

    suspend fun deleteIdea(ideaId: String): BackendResult<IdeaDeleteResponse> {
        val id = runCatching { java.util.UUID.fromString(ideaId.trim()).toString() }.getOrNull()
            ?: return invalidResponse()
        return delete("/api/v1/ideas/$id")
    }

    suspend fun fetchTodayTasks(): BackendResult<TodayTasksResponse> =
        get("/api/v1/tasks/today")

    suspend fun fetchTasksOverview(): BackendResult<ai.lifemanager.escalator.net.dto.TasksOverviewResponse> =
        get("/api/v1/tasks/overview")

    suspend fun fetchScheduleBriefing(): BackendResult<ScheduleBriefingResponse> =
        get("/api/v1/schedule/briefing")

    suspend fun fetchSystemStatus(): BackendResult<SystemStatusResponse> =
        get("/api/v1/system/status")

    suspend fun getAppUpdateInfo(): BackendResult<AppUpdateInfoResponse> =
        get("/api/v1/system/app-update")

    suspend fun stopTimer(taskId: String, reason: String = "cancelled"): BackendResult<TimerCancellation> {
        require(java.util.UUID.fromString(taskId).toString() == taskId)
        require(reason in setOf("cancelled", "elapsed"))
        return post<TimerCancellation>("/api/v1/timers/$taskId/stop", "{\"reason\":\"$reason\"}") { raw ->
            require(BackendJson.format.decodeFromString<TimerCancellation>(raw).taskId == taskId)
        }
    }

    suspend fun fetchHomeworkArtifact(taskId: String): BackendResult<String> {
        val trimmed = taskId.trim()
        if (trimmed.isEmpty()) return invalidResponse()
        return executeRawTextRequest("/api/v1/tasks/$trimmed/artifact")
    }

    suspend fun markHomeworkReviewed(taskId: String): BackendResult<HomeworkReviewResponse> {
        val trimmed = taskId.trim()
        if (trimmed.isEmpty()) return invalidResponse()
        return post("/api/v1/tasks/$trimmed/artifact/review", "{}")
    }

    suspend fun completeTask(
        taskId: String,
        actualDurationMin: Int? = null,
        completionNote: String? = null
    ): BackendResult<TaskLifecycleResponse> {
        val trimmed = taskId.trim()
        if (trimmed.isEmpty()) return invalidResponse()
        val payload = buildJsonObject {
            actualDurationMin?.let { put("actual_duration_min", it) }
            completionNote?.trim()?.takeIf { it.isNotEmpty() }?.let { put("completion_note", it) }
        }.toString()
        return post("/api/v1/tasks/$trimmed/complete", payload)
    }

    suspend fun startTask(
        taskId: String,
        checkInAfterMin: Int? = null
    ): BackendResult<TaskLifecycleResponse> {
        val trimmed = taskId.trim()
        if (trimmed.isEmpty()) return invalidResponse()
        val payload = buildJsonObject {
            checkInAfterMin?.let { put("check_in_after_min", it) }
        }.toString()
        return post("/api/v1/tasks/$trimmed/start", payload)
    }

    suspend fun snoozeTask(
        taskId: String,
        minutes: Int = 15,
        reason: String? = null
    ): BackendResult<TaskLifecycleResponse> {
        val trimmed = taskId.trim()
        if (trimmed.isEmpty()) return invalidResponse()
        val payload = buildJsonObject {
            put("minutes", minutes)
            reason?.trim()?.takeIf { it.isNotEmpty() }?.let { put("reason", it) }
        }.toString()
        return post("/api/v1/tasks/$trimmed/snooze", payload)
    }

    suspend fun updateTask(
        taskId: String,
        request: TaskUpdateRequest
    ): BackendResult<TaskLifecycleResponse> {
        val id = runCatching { java.util.UUID.fromString(taskId.trim()).toString() }.getOrNull()
            ?: return invalidResponse()
        return patch("/api/v1/tasks/$id", BackendJson.format.encodeToString(request))
    }

    suspend fun cancelTask(
        taskId: String,
        reason: String? = null,
        cancelSeries: Boolean = false
    ): BackendResult<TaskLifecycleResponse> {
        val trimmed = taskId.trim()
        if (trimmed.isEmpty()) return invalidResponse()
        val payload = buildJsonObject {
            reason?.trim()?.takeIf { it.isNotEmpty() }?.let { put("reason", it) }
            if (cancelSeries) put("cancel_series", true)
        }.toString()
        return post("/api/v1/tasks/$trimmed/cancel", payload)
    }

    suspend fun syncLiveSessionImage(
        sessionId: String,
        image: AttachedImagePayload?
    ): BackendResult<JsonObject> {
        val trimmed = sessionId.trim()
        if (trimmed.isEmpty()) return invalidResponse()
        val path = "/api/v1/live-voice/$trimmed/image"
        return if (image != null) {
            val payload = buildJsonObject {
                put("image_base64", image.base64)
                put("image_mime_type", image.mimeType)
            }.toString()
            post(path, payload)
        } else {
            executeRequest(path, bodyFactory = null, method = "DELETE")
        }
    }

    suspend fun getUsageAnalyticsSummary(
        range: String = "24h",
        startIso: String? = null,
        endIso: String? = null,
        model: String? = null,
        purpose: String? = null
    ): BackendResult<UsageAnalyticsSummaryResponse> {
        val path = buildQueryPath(
            "/api/v1/analytics/usage/summary",
            listOf(
                "range" to range,
                "start_iso" to startIso,
                "end_iso" to endIso,
                "model" to model,
                "purpose" to purpose
            )
        )
        return get(path)
    }

    suspend fun getUsageAnalyticsHistory(
        range: String = "24h",
        startIso: String? = null,
        endIso: String? = null,
        model: String? = null,
        purpose: String? = null,
        outcome: String? = null,
        limit: Int = 30,
        offset: Int = 0
    ): BackendResult<UsageHistoryResponse> {
        val path = buildQueryPath(
            "/api/v1/analytics/usage/history",
            listOf(
                "range" to range,
                "start_iso" to startIso,
                "end_iso" to endIso,
                "model" to model,
                "purpose" to purpose,
                "outcome" to outcome,
                "limit" to limit.coerceIn(1, 100).toString(),
                "offset" to offset.coerceAtLeast(0).toString()
            )
        )
        return get(path)
    }

    suspend fun getUsageAnalyticsTurns(
        range: String = "24h",
        startIso: String? = null,
        endIso: String? = null,
        model: String? = null,
        purpose: String? = null,
        outcome: String? = null,
        limit: Int = 20,
        offset: Int = 0
    ): BackendResult<UsageTurnsResponse> {
        val path = buildQueryPath(
            "/api/v1/analytics/usage/turns",
            listOf(
                "range" to range,
                "start_iso" to startIso,
                "end_iso" to endIso,
                "model" to model,
                "purpose" to purpose,
                "outcome" to outcome,
                "limit" to limit.coerceIn(1, 100).toString(),
                "offset" to offset.coerceAtLeast(0).toString()
            )
        )
        return get(path)
    }

    suspend fun syncAppUsage(
        request: AppUsageSyncRequest
    ): BackendResult<AppUsageSyncResponse> {
        val payload = BackendJson.format.encodeToString(request)
        return post("/api/v1/analytics/app-usage/sync", payload)
    }

    suspend fun getAppUsageSummary(
        range: String = "today",
        startIso: String? = null,
        endIso: String? = null,
        packageName: String? = null,
        category: String? = null
    ): BackendResult<AppUsageSummaryResponse> {
        val path = buildQueryPath(
            "/api/v1/analytics/app-usage/summary",
            listOf(
                "range" to range,
                "start_iso" to startIso,
                "end_iso" to endIso,
                "package_name" to packageName,
                "category" to category
            )
        )
        return get(path)
    }

    suspend fun deleteAllAppUsage(): BackendResult<AppUsageDeleteResponse> =
        delete("/api/v1/analytics/app-usage")

    suspend fun fetchFinanceOverview(range: String = "month"): BackendResult<FinanceOverviewResponse> {
        val cleanRange = if (range == "week") "week" else "month"
        return get("/api/v1/finance/overview?range=$cleanRange")
    }

    suspend fun createFinanceTransaction(
        request: FinanceTransactionCreateRequest
    ): BackendResult<FinanceTransactionItem> =
        post("/api/v1/finance/transactions", BackendJson.format.encodeToString(request))

    suspend fun updateFinanceTransaction(
        txId: String,
        request: FinanceTransactionUpdateRequest
    ): BackendResult<FinanceTransactionItem> {
        val id = runCatching { java.util.UUID.fromString(txId.trim()).toString() }.getOrNull()
            ?: return invalidResponse()
        return patch("/api/v1/finance/transactions/$id", BackendJson.format.encodeToString(request))
    }

    suspend fun deleteFinanceTransaction(txId: String): BackendResult<FinanceDeleteResponse> {
        val id = runCatching { java.util.UUID.fromString(txId.trim()).toString() }.getOrNull()
            ?: return invalidResponse()
        return delete("/api/v1/finance/transactions/$id")
    }

    suspend fun updateFinanceSettings(
        request: FinanceSettingsUpdateRequest
    ): BackendResult<FinanceSettingsResponse> =
        put("/api/v1/finance/settings", BackendJson.format.encodeToString(request))

    private fun buildQueryPath(basePath: String, params: List<Pair<String, String?>>): String {
        val encoded = params.mapNotNull { (key, rawValue) ->
            val trimmed = rawValue?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            "${URLEncoder.encode(key, Charsets.UTF_8.name())}=${URLEncoder.encode(trimmed, Charsets.UTF_8.name())}"
        }
        return if (encoded.isEmpty()) basePath else "$basePath?${encoded.joinToString("&")}"
    }

    private suspend inline fun <reified T> get(
        path: String,
        crossinline validate: (String) -> Unit = {}
    ): BackendResult<T> = executeRequest(path, bodyFactory = null, method = "GET", validate = validate)

    private suspend inline fun <reified T> post(
        path: String,
        payload: String,
        crossinline validate: (String) -> Unit = {}
    ): BackendResult<T> = executeRequest(
        path,
        bodyFactory = { MutationBody(payload.toRequestBody("application/json; charset=utf-8".toMediaType())) },
        method = "POST",
        validate = validate
    )

    private suspend inline fun <reified T> put(
        path: String,
        payload: String,
        crossinline validate: (String) -> Unit = {}
    ): BackendResult<T> = executeRequest(
        path,
        bodyFactory = { MutationBody(payload.toRequestBody("application/json; charset=utf-8".toMediaType())) },
        method = "PUT",
        validate = validate
    )

    private suspend inline fun <reified T> patch(
        path: String,
        payload: String,
        crossinline validate: (String) -> Unit = {}
    ): BackendResult<T> = executeRequest(
        path,
        bodyFactory = { MutationBody(payload.toRequestBody("application/json; charset=utf-8".toMediaType())) },
        method = "PATCH",
        validate = validate
    )

    private suspend inline fun <reified T> delete(
        path: String,
        crossinline validate: (String) -> Unit = {}
    ): BackendResult<T> = executeRequest(
        path,
        bodyFactory = null,
        method = "DELETE",
        validate = validate
    )

    private suspend inline fun <reified T> executeRequest(
        path: String,
        noinline bodyFactory: (() -> RequestBody)? = null,
        method: String = if (bodyFactory != null) "POST" else "GET",
        crossinline validate: (String) -> Unit = {}
    ): BackendResult<T> = executeRoutedRequest(path, method, bodyFactory) { responseBody ->
        validate(responseBody)
        BackendJson.format.decodeFromString<T>(responseBody)
    }

    private suspend fun executeRawTextRequest(path: String): BackendResult<String> =
        executeRoutedRequest(path, "GET", bodyFactory = null) { text ->
            require(text.isNotBlank())
            text
        }

    private sealed interface AttemptOutcome<out T> {
        data class Success<T>(val value: T) : AttemptOutcome<T>
        data class Failure(
            val failure: BackendResult.Failure,
            val stage: RequestFailureStage,
            val reason: String
        ) : AttemptOutcome<Nothing>
    }

    private suspend fun <T> executeRoutedRequest(
        path: String,
        method: String,
        bodyFactory: (() -> RequestBody)?,
        decode: (String) -> T
    ): BackendResult<T> {
        val candidates = routeProvider?.candidatesFor(path)?.takeIf { it.isNotEmpty() }
            ?: listOf(RouteCandidate(BackendNode.GCP, baseUrl))

        for ((index, candidate) in candidates.withIndex()) {
            val hasFallback = index + 1 < candidates.size && candidate.node == BackendNode.PC
            val attemptFactory = if (hasFallback && callFactory is OkHttpClient && pcConnectTimeoutMs > 0L) {
                callFactory.newBuilder()
                    .connectTimeout(pcConnectTimeoutMs, TimeUnit.MILLISECONDS)
                    .build()
            } else {
                callFactory
            }
            val startedNs = System.nanoTime()
            when (val outcome = executeSingleAttempt(candidate.baseUrl, path, method, bodyFactory?.invoke(), attemptFactory, decode)) {
                is AttemptOutcome.Success -> {
                    val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
                    routeProvider?.recordSuccess(candidate.node, elapsedMs)
                    return BackendResult.Success(outcome.value)
                }
                is AttemptOutcome.Failure -> {
                    if (hasFallback && BackendRoutePolicy.shouldFailoverToFallback(method, path, outcome.stage, outcome.failure.httpStatus)) {
                        routeProvider?.recordPcFailure(outcome.reason)
                        continue
                    }
                    if (candidate.node == BackendNode.PC &&
                        (outcome.stage != RequestFailureStage.HTTP_STATUS || outcome.failure.httpStatus !in 400..499)
                    ) {
                        routeProvider?.recordPcFailure(outcome.reason)
                    }
                    return outcome.failure
                }
            }
        }
        return BackendResult.Failure(BackendResult.Kind.CONFIGURATION, "Не найден рабочий адрес сервера.")
    }

    private suspend fun <T> executeSingleAttempt(
        targetBaseUrl: String,
        path: String,
        method: String,
        body: RequestBody?,
        factory: Call.Factory,
        decode: (String) -> T
    ): AttemptOutcome<T> {
        val call = try {
            val builder = Request.Builder()
                .url("${targetBaseUrl.trimEnd('/')}$path")
                .header("Authorization", "Bearer $deviceToken")
            builder.method(method, body)
            factory.newCall(builder.build())
        } catch (error: IllegalArgumentException) {
            return AttemptOutcome.Failure(
                BackendResult.Failure(BackendResult.Kind.CONFIGURATION, "Некорректный адрес сервера в настройках приложения."),
                RequestFailureStage.HTTP_STATUS,
                "invalid_url"
            )
        }

        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (call.isCanceled() || !continuation.isActive) return
                    val stage = BackendRoutePolicy.classifyNetworkException(e)
                    continuation.resume(
                        AttemptOutcome.Failure(
                            networkFailure(e),
                            stage,
                            e.message ?: e.javaClass.simpleName
                        )
                    )
                }

                override fun onResponse(call: Call, response: Response) {
                    // Keep cancellation linked to the Call until the entire body is read and closed.
                    val result: AttemptOutcome<T> = response.use {
                        if (!it.isSuccessful) {
                            AttemptOutcome.Failure(
                                httpFailure(it.code),
                                RequestFailureStage.HTTP_STATUS,
                                "HTTP ${it.code}"
                            )
                        } else {
                            try {
                                val responseBody = it.body?.string().orEmpty()
                                AttemptOutcome.Success(decode(responseBody))
                            } catch (error: IOException) {
                                AttemptOutcome.Failure(
                                    networkFailure(error),
                                    RequestFailureStage.RESPONSE_READ_OR_TIMEOUT,
                                    error.message ?: error.javaClass.simpleName
                                )
                            } catch (error: SerializationException) {
                                AttemptOutcome.Failure(invalidResponse(), RequestFailureStage.HTTP_STATUS, "invalid_response")
                            } catch (error: IllegalArgumentException) {
                                AttemptOutcome.Failure(invalidResponse(), RequestFailureStage.HTTP_STATUS, "invalid_response")
                            } catch (error: IllegalStateException) {
                                AttemptOutcome.Failure(invalidResponse(), RequestFailureStage.HTTP_STATUS, "invalid_response")
                            } catch (error: ClassCastException) {
                                AttemptOutcome.Failure(invalidResponse(), RequestFailureStage.HTTP_STATUS, "invalid_response")
                            }
                        }
                    }
                    continuation.resume(result)
                }
            })
        }
    }

    private fun networkFailure(error: IOException): BackendResult.Failure {
        ClientDiagnosticsReporter.report(
            source = "rest_client",
            code = if (error is InterruptedIOException) "timeout" else "network_error",
            message = error.message ?: error.javaClass.simpleName
        )
        return if (error is InterruptedIOException) {
            BackendResult.Failure(BackendResult.Kind.TIMEOUT, "Сервер не ответил вовремя. Результат действия пока неизвестен.")
        } else {
            BackendResult.Failure(BackendResult.Kind.NETWORK, "Не удалось получить ответ сервера. Проверьте интернет и доступ приложения к локальной сети.")
        }
    }

    private fun invalidResponse(): BackendResult.Failure {
        ClientDiagnosticsReporter.report("rest_client", "invalid_response", "Сервер прислал некорректный ответ")
        return BackendResult.Failure(
            BackendResult.Kind.INVALID_RESPONSE,
            "Сервер прислал некорректный ответ. Результат действия не удалось подтвердить."
        )
    }

    private fun httpFailure(status: Int): BackendResult.Failure {
        ClientDiagnosticsReporter.report("rest_client", "http_$status", "HTTP $status failure")
        val message = when (status) {
            401 -> "Сервер отклонил доступ. Проверьте токен устройства в настройках подключения."
            403 -> "Сессия диалога истекла или недоступна. Начните новый диалог."
            409 -> "Состояние задачи изменилось или запрос уже выполняется. Дождитесь завершения и обновите состояние."
            422 -> "Сервер не принял параметры запроса. Проверьте данные задачи."
            429 -> "Лимит запросов исчерпан. Попробуйте позже."
            else -> "Не удалось получить подтверждение от сервера (HTTP $status)."
        }
        return BackendResult.Failure(BackendResult.Kind.HTTP, message, status)
    }

    // OkHttp can repeat a 503/Retry-After: 0 even with connection recovery disabled.
    private class MutationBody(private val delegate: RequestBody) : RequestBody() {
        override fun contentType() = delegate.contentType()
        override fun contentLength() = delegate.contentLength()
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) = delegate.writeTo(sink)
    }
}
