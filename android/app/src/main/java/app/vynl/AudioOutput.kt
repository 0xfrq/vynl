package app.vynl

import android.content.Context
import android.media.MediaRouter

data class AudioOutput(
    val id: Int,
    val name: String,
    val bluetooth: Boolean,
    val speaker: Boolean,
    val selected: Boolean,
)

@Suppress("DEPRECATION")
class AudioOutputs(context: Context) {
    private val router = context.getSystemService(Context.MEDIA_ROUTER_SERVICE) as MediaRouter
    private val type = MediaRouter.ROUTE_TYPE_LIVE_AUDIO

    private fun routes(): List<MediaRouter.RouteInfo> {
        val found = mutableListOf<MediaRouter.RouteInfo>()
        fun add(route: MediaRouter.RouteInfo?) {
            if (route == null || !route.isEnabled) return
            if (route.deviceType != MediaRouter.RouteInfo.DEVICE_TYPE_SPEAKER &&
                route.deviceType != MediaRouter.RouteInfo.DEVICE_TYPE_BLUETOOTH
            ) return
            val name = runCatching { route.name?.toString().orEmpty() }.getOrDefault("")
            if (found.none { it.deviceType == route.deviceType && it.name?.toString().orEmpty() == name }) {
                found += route
            }
        }
        runCatching { add(router.defaultRoute) }
        runCatching { add(router.getSelectedRoute(type)) }
        val count = runCatching { router.routeCount }.getOrDefault(0)
        for (index in 0 until count) {
            runCatching { add(router.getRouteAt(index)) }
        }
        return found.sortedBy { if (it.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_SPEAKER) 0 else 1 }
    }

    fun list(): List<AudioOutput> {
        val selected = runCatching { router.getSelectedRoute(type) }.getOrNull()
        val selectedName = runCatching { selected?.name?.toString().orEmpty() }.getOrDefault("")
        return routes().mapIndexed { index, route ->
            val name = runCatching { route.name?.toString().orEmpty() }.getOrDefault("")
            AudioOutput(
                id = index,
                name = name,
                bluetooth = route.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_BLUETOOTH,
                speaker = route.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_SPEAKER,
                selected = selected != null &&
                    selected.deviceType == route.deviceType && selectedName == name,
            )
        }
    }

    fun select(id: Int): Boolean = runCatching {
        val route = routes().getOrNull(id) ?: return false
        router.selectRoute(type, route)
        true
    }.getOrDefault(false)
}
