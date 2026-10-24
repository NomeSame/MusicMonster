package com.nomesame.musicmonster.model

/** Immutable search snapshot, independent of Android URIs and playback state. */
data class SearchDocument(val id: String, val title: String, val fileName: String? = null)
