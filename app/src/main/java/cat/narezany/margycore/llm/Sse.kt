package cat.narezany.margycore.llm

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import okio.BufferedSource

/**
 * Минимальный разбор Server-Sent Events.
 * Нам нужны только данные: имя события и так лежит внутри JSON.
 */
fun BufferedSource.sseData(): Flow<String> = flow {
    while (true) {
        val line = readUtf8Line() ?: break
        if (!line.startsWith("data:")) continue
        val data = line.substring(5).trim()
        if (data.isEmpty()) continue
        emit(data)
    }
}
