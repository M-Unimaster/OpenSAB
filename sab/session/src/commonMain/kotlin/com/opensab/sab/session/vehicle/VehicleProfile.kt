package com.opensab.sab.session.vehicle

/** What the rider says the cluster is. Nothing over the link reports it. */
enum class ClusterDisplay(val code: Int) {
    COLOR(0), SEGMENT(1);
    companion object {
        fun fromCode(code: Int?): ClusterDisplay = entries.firstOrNull { it.code == code } ?: COLOR
    }
}

enum class BodyStyle(val code: Int) {
    GENERIC(0), NAKED(1), SPORT(2), ADVENTURE(3), TOURING(4), CUSTOM(5), SCOOTER(6);
    companion object {
        fun fromCode(code: Int?): BodyStyle = entries.firstOrNull { it.code == code } ?: GENERIC
    }
}

/** The rider's half of a vehicle. A null [name] keeps whatever name the identity record carries. */
data class VehicleProfile(
    val name: String? = null,
    val bodyStyle: BodyStyle = BodyStyle.GENERIC,
    val clusterDisplay: ClusterDisplay = ClusterDisplay.COLOR
) {
    override fun toString(): String =
        "VehicleProfile(named=${name != null}, bodyStyle=$bodyStyle, clusterDisplay=$clusterDisplay)"
}

/** Applies a stored profile on top of an identity read. */
fun KnownVehicle.withProfile(profile: VehicleProfile?): KnownVehicle =
    if (profile == null) this
    else copy(
        displayName = profile.name ?: displayName,
        bodyStyle = profile.bodyStyle,
        clusterDisplay = profile.clusterDisplay
    )
