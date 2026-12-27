package com.opensab.sab.session.vehicle

import com.opensab.logging.Log
import com.opensab.sab.session.coroutines.runCatchingCancellable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

object VehicleProfileCodec {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Dto(val name: String? = null, val bodyStyle: Int? = null, val clusterDisplay: Int? = null)

    fun encode(profile: VehicleProfile): String = json.encodeToString(
        Dto(profile.name, profile.bodyStyle.code, profile.clusterDisplay.code)
    )

    /** Returns [VehicleProfile] defaults when the stored record is unreadable. */
    fun decode(raw: String): VehicleProfile = runCatchingCancellable {
        json.decodeFromString<Dto>(raw).let {
            VehicleProfile(it.name, BodyStyle.fromCode(it.bodyStyle), ClusterDisplay.fromCode(it.clusterDisplay))
        }
    }.getOrElse { cause ->
        // The decoder quotes its input in the message, and the profile holds the rider's own name for it.
        Log.w("Unreadable vehicle profile, using defaults: %s", cause.javaClass.simpleName)
        VehicleProfile()
    }
}
