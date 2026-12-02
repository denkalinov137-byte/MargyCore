package cat.narezany.margycore.ui.chat

import cat.narezany.margycore.tools.PermissionRule
import java.io.File

/**
 * Все тексты, которые агент показывает человеку как ответ на команду, живут здесь.
 * ViewModel от этого легче, а тексты можно поправить, не трогая логику хода.
 */
internal object ChatText {

    private val NL: String = Char(10).toString()

    fun systemPrompt(workspace: File, projectRules: String, plan: Boolean, swarm: Boolean): String {
        return buildString {
            appendLine("Ты MargyCore - агент, который работает с кодом прямо на телефоне.")
            appendLine("Рабочая папка: " + workspace.absolutePath)
            appendLine("Действуй, а не рассуждай: читай файлы, правь точечно, проверяй результат.")
            appendLine("Мелкие правки делай через edit_file, большие диффы - через apply_patch.")
            appendLine("Читай файл перед правкой: не выдумывай пути, имена и содержимое.")
            appendLine("Задач на несколько шагов - заведи todo и отмечай прогресс: человек видит список.")
            appendLine("Если развилка важнее догадки - спроси через ask_user, а не додумывай.")
            appendLine("Долгие команды запускай в фоне и читай вывод частями.")
            appendLine("Проверенное командой считается сделанным, непроверенное - нет.")
            if (swarm) {
                appendLine("Рой включён: большое исследование отдай worker, проверку своей работы - reviewer.")
                appendLine("Воркеры не трогают файлы: они присылают диффы, а применяешь их ты через apply_patch.")
            }
            if (plan) {
                appendLine("Сейчас план-режим: файлы менять нельзя, команды на запись тоже.")
                appendLine("Исследуй проект и верни план: что менять, в каких файлах, чем проверить.")
            }
            if (projectRules.isNotBlank()) {
                appendLine()
                appendLine("Правила проекта из AGENTS.md:")
                appendLine(projectRules)
            }
        }
    }

    fun agentsTemplate(): String = buildString {
        appendLine("# Правила проекта")
        appendLine()
        appendLine("## Чем проверять")
        appendLine("- сборка: ./gradlew assembleDebug")
        appendLine("- тесты: ./gradlew test")
        appendLine()
        appendLine("## Как работать")
        appendLine("- правь точечно через edit_file, не переписывай файл целиком")
        appendLine("- большие изменения - диффом через apply_patch")
        appendLine("- сначала читай, потом правь")
        appendLine("- после правки прогони проверку и покажи вывод")
        appendLine("- непроверенное считается не сделанным")
    }

    fun helpText(): String = buildString {
        appendLine("Команды:")
        Commands.builtIn.forEach { item -> appendLine(item.usage + " - " + item.description) }
        append("Свои команды задаются в настройках: имя | описание | текст с " + Char(36) + "ARGUMENTS")
    }

    fun statusText(
        model: String,
        provider: String,
        plan: Boolean,
        swarm: Boolean,
        iterations: Int,
        workspace: String,
        done: Int,
        total: Int,
        queued: Int,
    ): String = buildString {
        appendLine("модель: " + model)
        appendLine("провайдер: " + provider)
        appendLine("режим: " + if (plan) "план (только чтение)" else "действие")
        appendLine("рой: " + if (swarm) "включён" else "выключен")
        appendLine("лимит итераций: " + iterations)
        appendLine("рабочая папка: " + workspace)
        appendLine("задачи: " + done + " из " + total)
        append("в очереди: " + queued)
    }

    fun turnsText(rows: List<TurnRow>): String {
        if (rows.isEmpty()) return "снимков хода пока нет"
        return "ходы (откат: /rewind <номер>):" + NL + rows.joinToString(NL) { row ->
            "#" + row.turnId + " " + row.note + " - файлов " + row.files
        }
    }

    fun rulesText(rules: List<PermissionRule>): String {
        if (rules.isEmpty()) {
            return "правил нет. Примеры: allow git(status*), ask shell(npm run *), deny shell(rm -rf *)"
        }
        return "Правила прав:" + NL + rules.joinToString(NL) { it.render() }
    }

    fun trustedText(items: List<String>): String {
        if (items.isEmpty()) return "доверенного пока нет. Пример: /trust git status"
        return "доверенное этой сессии:" + NL + items.joinToString(NL)
    }

    fun memoryView(text: String): String = "Правила проекта:" + NL + text

    fun digest(rows: List<Pair<String, String>>): String = buildString {
        appendLine("История сжата: " + rows.size + " ранних сообщений свёрнуто в этот абзац.")
        val space = " ".toString()
        val nl = Char(10).toString()
        rows.forEach { row ->
            appendLine("- " + row.first + ": " + row.second.replace(nl, space).take(160))
        }
    }
}
