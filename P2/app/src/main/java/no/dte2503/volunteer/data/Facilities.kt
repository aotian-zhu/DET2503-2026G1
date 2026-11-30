package no.dte2503.volunteer.data

// Fixed colors are deliberately independent of light/dark surface colors.
// White symbols have at least 4.5:1 contrast; a white halo separates them from OSM.
enum class FacilityKind(val label: String, val symbol: String, val color: Int) {
    HUB("Volunteer hub", "H", 0xFF003DA6.toInt()),
    MEDICAL("First aid", "+", 0xFFAD0038.toInt()),
    TOILETS("Toilets", "WC", 0xFF5821A3.toInt()),
    FOOD("Food and drinks", "F", 0xFF873C00.toInt()),
    INFORMATION("Information", "i", 0xFF005A70.toInt()),
    PARKING("Parking", "P", 0xFF344054.toInt()),
    TRANSPORT("Transport", "T", 0xFF00613C.toInt()),
    REST("Rest and supplies", "R", 0xFF48429B.toInt()),
}

fun facilityKind(location: ServiceLocation): FacilityKind {
    val name = (location.id + " " + location.name).lowercase().replace('_', ' ')
    return when {
        "hub" in name -> FacilityKind.HUB
        listOf("first aid", "medical").any(name::contains) -> FacilityKind.MEDICAL
        listOf("toilet", "restroom", " wc").any(name::contains) -> FacilityKind.TOILETS
        listOf("food", "cafe", "café", "canteen").any(name::contains) -> FacilityKind.FOOD
        "parking" in name -> FacilityKind.PARKING
        listOf("station", "shuttle", "transport").any(name::contains) -> FacilityKind.TRANSPORT
        listOf("rest point", "suppl", "break").any(name::contains) -> FacilityKind.REST
        else -> FacilityKind.INFORMATION
    }
}

fun filterFacilities(locations: List<ServiceLocation>, query: String, kind: FacilityKind?): List<ServiceLocation> {
    val term = query.trim().lowercase()
    return locations.filter { location ->
        (kind == null || facilityKind(location) == kind) &&
            (term.isEmpty() || (location.name + " " + location.description + " " + facilityKind(location).label).lowercase().contains(term))
    }
}

fun handoverSummary(data: VolunteerData, note: String, pending: Int, demo: Boolean, preparedAt: String): String = buildString {
    appendLine("ARENA COMPANION · SHIFT HANDOVER")
    appendLine("Prepared: " + preparedAt)
    appendLine(if (demo) "DEMO · Fictional assignments; saved on this device." else "Saved account snapshot · Confirm urgent changes with your coordinator.")
    appendLine("Volunteer: " + data.profile.displayName)
    appendLine("Shift: " + data.shift.title + " · " + data.shift.startTime + "–" + data.shift.endTime)
    appendLine("Meeting point: " + (data.locations.firstOrNull { it.id == data.shift.meetingPointId }?.name ?: "Not assigned"))
    appendLine("Completed: " + data.tasks.count { it.status == TaskStatus.DONE } + "/" + data.tasks.size)
    appendLine(if (pending > 0) "SYNC: " + pending + " saved changes still waiting. This is not server confirmation." else if (demo) "SYNC: Demo changes stay on this device." else "SYNC: No local task/read changes waiting; this is a saved snapshot.")
    appendLine()
    appendLine("REMAINING ASSIGNMENTS")
    val open = data.tasks.filter { it.status != TaskStatus.DONE }.sortedBy { it.dueTime }
    if (open.isEmpty()) appendLine("No unfinished assignments.")
    open.forEach { task ->
        val place = data.locations.firstOrNull { it.id == task.locationId }?.name ?: task.place.area.orEmpty()
        appendLine(task.dueTime + " · " + task.title + " · " + task.status.name.lowercase().replace('_', ' ') + " · " + place)
    }
    appendLine()
    appendLine("HANDOVER NOTES")
    appendLine(note.trim().ifBlank { "No additional notes." })
}
