package ai.lifemanager.escalator.assist

import ai.lifemanager.escalator.live.ClockTimerRequestStatus
import ai.lifemanager.escalator.live.LiveToolAction

object LiveActionFormatter {
    fun formatBadge(action: LiveToolAction): String? = when (action) {
        is LiveToolAction.TimerCancelled -> "Таймер остановлен на этом телефоне"
        is LiveToolAction.Rejected -> action.message
        is LiveToolAction.ReadOnlyCancelled -> null
        is LiveToolAction.TaskCreated -> when {
            action.directive?.timerSeconds != null -> "Таймер сохранён на телефоне: ${action.title}"
            action.timerSeconds != null -> when (action.clockStatus) {
                ClockTimerRequestStatus.REQUEST_SENT ->
                    "Напоминание сохранено; в Часы отправлен запрос. Запуск таймера не подтверждён: ${action.title}"
                else ->
                    "Напоминание сохранено; таймер в Часах не подтверждён: ${action.title}"
            }
            action.directive != null -> "Задача и будильник сохранены: ${action.title}"
            else -> "Задача создана: ${action.title}"
        }
        is LiveToolAction.TaskCompleted -> "Выполнено: ${action.title}"
        is LiveToolAction.TaskCancelled -> "Отменено: ${action.title}"
        is LiveToolAction.TaskUpdated -> if (action.generation != null) {
            "Задача и напоминание обновлены: ${action.title}"
        } else {
            "Задача обновлена: ${action.title}"
        }
        is LiveToolAction.Rescheduled -> "Перенос подтверждён: ${action.confirmation.fallbackAction.orEmpty()}"
        is LiveToolAction.TaskShifted -> "Задача перенесена"
        is LiveToolAction.AlarmSynced -> "Будильник сохранён на телефоне"
        is LiveToolAction.StudyStarted -> action.session.openingQuestion
        is LiveToolAction.IdeaSaved -> "Идея сохранена: ${action.title}"
        is LiveToolAction.FinanceUpdated -> action.summary
        is LiveToolAction.QuestionAnswered -> if (action.hasImage) "Ответ по скриншоту" else "Ответ получен"
        is LiveToolAction.Other -> "Команда подтверждена сервером"
    }
}
