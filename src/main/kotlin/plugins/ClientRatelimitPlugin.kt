package dev.xyze.lychee.plugins

import io.ktor.client.plugins.api.ClientPlugin
import io.ktor.client.plugins.api.Send
import io.ktor.client.plugins.api.createClientPlugin
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

data class ClientRatelimitConfig(
    val requestBlock: Duration = 3.seconds,
    val requestMax: Int = 1,
)

private data class DomainBlock(
    val mutex: Mutex = Mutex(),
    var nextRefresh: Instant = Instant.DISTANT_PAST,
    var requestCount: Int,
)

val ClientRatelimit: ClientPlugin<ClientRatelimitConfig> = createClientPlugin(
    "ClientRatelimit",
    createConfiguration = ::ClientRatelimitConfig,
) {
    val defaultMax = pluginConfig.requestMax
    val defaultDuration = pluginConfig.requestBlock

    val domainBlocks: MutableMap<String, DomainBlock> = ConcurrentHashMap<String, DomainBlock>()

    on(Send) { request ->
        val domain = request.url.host

        val block = domainBlocks.getOrPut(domain) {
            DomainBlock(requestCount = defaultMax)
        }

        try {
            block.mutex.withLock {
                val waitPeriod = block.nextRefresh - Clock.System.now()
                if (block.requestCount <= 0) {
                    delay(waitPeriod)
                    block.requestCount = defaultMax
                }

                block.requestCount--

                proceed(request)
            }
        } finally {
            // nextRefresh should be based on when the request actually completed
            block.nextRefresh = Clock.System.now() + defaultDuration
        }
    }
}