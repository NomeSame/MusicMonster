package com.nomesame.musicmonster.model

enum class PlaylistTransferOutcome {
    IMPORT_SUCCEEDED, IMPORT_UNCHANGED, IMPORT_EMPTY, IMPORT_UNREADABLE, IMPORT_INVALID, IMPORT_TOO_LARGE,
    EXPORT_SUCCEEDED, EXPORT_FAILED,
}

/** An unacknowledged transfer result; repeated identical outcomes remain distinct. */
data class PlaylistTransferNotice(val id: Long, val outcome: PlaylistTransferOutcome)
