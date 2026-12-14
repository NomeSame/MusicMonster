package com.nomesame.musicmonster

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.annotation.OptIn
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import com.nomesame.musicmonster.audio.EqualizerController
import com.nomesame.musicmonster.data.MediaAppearanceRepository
import com.nomesame.musicmonster.playback.MediaArtworkLoader
import com.nomesame.musicmonster.data.BackgroundRepository
import com.nomesame.musicmonster.data.SeekSettingsRepository
import com.nomesame.musicmonster.data.LanguageRepository
import com.nomesame.musicmonster.model.AppLanguage
import com.nomesame.musicmonster.data.PlaylistRepository
import com.nomesame.musicmonster.data.SongRepository
import com.nomesame.musicmonster.data.SongReferenceRepository
import com.nomesame.musicmonster.data.floatOr
import com.nomesame.musicmonster.data.intOr
import com.nomesame.musicmonster.data.stringOr
import com.nomesame.musicmonster.data.unitFloat
import com.nomesame.musicmonster.data.PlaylistCodec
import com.nomesame.musicmonster.model.Playlist
import com.nomesame.musicmonster.model.PlaylistTransferNotice
import com.nomesame.musicmonster.model.PlaylistTransferOutcome
import com.nomesame.musicmonster.playback.PlaybackConnection
import com.nomesame.musicmonster.ui.theme.DefaultAccent
import com.nomesame.musicmonster.ui.theme.PaletteEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Holds UI state and orchestrates the repositories, audio controller and
 * playback connection. Logic was moved verbatim from MainActivity; behavior is
 * unchanged. Owning these in the ViewModel keeps them alive across config
 * changes and keeps the Activity thin.
 */
@OptIn(UnstableApi::class)
class MainViewModel(application: Application, savedState: SavedStateHandle = SavedStateHandle()) : AndroidViewModel(application) {

    val songSelection = SongSelectionController(savedState)

    private val app: Application get() = getApplication()
    val externalAudio = com.nomesame.musicmonster.state.ExternalAudioController(application, viewModelScope)
    private val prefs = application.getSharedPreferences("music_prefs", Context.MODE_PRIVATE)

    private val playlistRepository = PlaylistRepository(prefs, application.contentResolver)
    private val songRepository = SongRepository(application, prefs)
    private val songReferences = SongReferenceRepository(prefs)
    private val _libraryExclusions = MutableStateFlow(songReferences.libraryExclusions())
    val libraryExclusions = _libraryExclusions.asStateFlow()

    fun toggleLibraryExclusion(id: String) {
        viewModelScope.launch {
            withContext(NonCancellable) {
                val resolved = withContext(Dispatchers.IO) { songReferences.toggleLibraryExclusion(id) }
                _libraryExclusions.value = songReferences.libraryExclusions()
                if (MusicService.sessionToken != null) {
                    startPlaybackService(Intent(app, MusicService::class.java)
                        .setAction(MusicService.ACTION_UPDATE_LIBRARY_EXCLUSION)
                        .putExtra(MusicService.EXTRA_LIBRARY_SONG_ID, resolved))
                }
            }
        }
    }

    val library = com.nomesame.musicmonster.state.LibraryController(
        com.nomesame.musicmonster.data.LibrarySettingsRepository(prefs), savedState, viewModelScope)
    private var libraryCatalog = com.nomesame.musicmonster.model.LibraryCatalog()
    private val libraryLoader = com.nomesame.musicmonster.state.LibraryLoadController(
        viewModelScope, songRepository::observeCatalog,
        { catalog, complete ->
            libraryCatalog = catalog
            applyLibrarySongs(catalog.songs, complete)
        }, ::loadPlaylists)
    val libraryScanning = libraryLoader.scanning
    private val seekSettingsRepository = SeekSettingsRepository(prefs)
    private val _seekButtonsEnabled = MutableStateFlow(seekSettingsRepository.buttonsEnabled())
    val seekButtonsEnabled: StateFlow<Boolean> = _seekButtonsEnabled.asStateFlow()

    fun setSeekButtonsEnabled(enabled: Boolean) {
        seekSettingsRepository.setButtonsEnabled(enabled)
        _seekButtonsEnabled.value = enabled
    }

    private val _seekSeconds = MutableStateFlow(seekSettingsRepository.loadSeconds())
    val seekSeconds: StateFlow<Int> = _seekSeconds.asStateFlow()

    fun setSeekSeconds(seconds: Int) {
        _seekSeconds.value = seekSettingsRepository.saveSeconds(seconds)
    }

    private val backgroundRepository = BackgroundRepository(prefs)
    val artworkCrop = ArtworkCropState(MediaAppearanceRepository(prefs), viewModelScope) { appearance ->
        MediaArtworkLoader(application).loadPreview(appearance)
    }
    private val paletteEngine = PaletteEngine(application)
    private val languageRepository = LanguageRepository(application)
    private val _appLanguage = MutableStateFlow(languageRepository.load())
    val appLanguage: StateFlow<AppLanguage> = _appLanguage.asStateFlow()

    fun setAppLanguage(language: AppLanguage) {
        if (_appLanguage.value == language) return
        languageRepository.save(language)
        _appLanguage.value = language
        if (serviceStarted || MusicService.sessionToken != null) {
            startPlaybackService(Intent(app, MusicService::class.java)
                .setAction(MusicService.ACTION_REFRESH_NOTIFICATION))
        }
    }

    val extensions = com.nomesame.musicmonster.state.ExtensionController(application, viewModelScope) {
        loadSongs()
        if (MusicService.sessionToken != null) startPlaybackService(Intent(app, MusicService::class.java)
            .setAction(MusicService.ACTION_REFRESH_CATALOG))
    }

    val equalizerController = EqualizerController()
    val playbackConnection = PlaybackConnection(application, seekSettingsRepository::buttonsEnabled)
    val songRename = com.nomesame.musicmonster.state.SongRenameController(
        com.nomesame.musicmonster.data.SongRenameRepository(application),
        songReferences,
        viewModelScope, ::onSongRenamed,
    )

    private fun onSongRenamed(old: Song, renamed: Song) {
        _libraryExclusions.value = songReferences.libraryExclusions()
        playlists.forEach { playlist ->
            for (index in playlist.songIds.indices) if (playlist.songIds[index] == old.id) playlist.songIds[index] = renamed.id
        }
        songSelection.remap(old.id, renamed.id)
        _songs.value = MusicLogic.sortNatural(_songs.value.map { if (it.id == old.id) renamed else it })
        libraryCatalog = libraryCatalog.copy(songs = _songs.value)
        library.update(libraryCatalog)
        if (MusicService.sessionToken != null) {
            startPlaybackService(Intent(app, MusicService::class.java)
                .setAction(MusicService.ACTION_RENAME_SONG)
                .putExtra("rename_old_id", old.id).putExtra("rename_new_id", renamed.id)
                .putExtra("rename_uri", renamed.uri.toString()).putExtra("rename_title", renamed.title))
        }
        loadSongs() // Cancel a stale metadata pass that still contains the old document ID.
    }

    private val _songs = MutableStateFlow<List<Song>>(emptyList())
    val songs: StateFlow<List<Song>> = _songs.asStateFlow()

    val playlists = mutableStateListOf<Playlist>()
    private var playlistSequence = 0

    private val _playlistTransferNotices = MutableStateFlow<List<PlaylistTransferNotice>>(emptyList())
    val playlistTransferNotices = _playlistTransferNotices.asStateFlow()
    private var nextTransferNoticeId = 0L

    private fun reportPlaylistTransfer(outcome: PlaylistTransferOutcome) {
        _playlistTransferNotices.value += PlaylistTransferNotice(nextTransferNoticeId++, outcome)
    }

    fun acknowledgePlaylistTransfer(id: Long) {
        _playlistTransferNotices.value = _playlistTransferNotices.value.filterNot { it.id == id }
    }

    private var serviceStarted = false
    private var connected = false

    // True when the MediaSession never became available (e.g. audio
    // permission denied); UI uses this to stop the loading spinner.
    private val _playbackUnavailable = MutableStateFlow(false)
    val playbackUnavailable: StateFlow<Boolean> = _playbackUnavailable.asStateFlow()

    // User-selectable accent color, persisted as an ARGB int in prefs.
    private val _accentColor = MutableStateFlow(
        Color(prefs.intOr("accent_color", DefaultAccent.toArgb()))
    )
    val accentColor: StateFlow<Color> = _accentColor.asStateFlow()

    fun setAccentColor(color: Color) {
        prefs.edit().putInt("accent_color", color.toArgb()).apply()
        _accentColor.value = color
        // A live MusicService observes all appearance preferences directly.
        // Changing design alone must not start/restart playback or duplicate its refresh.
    }

    // --- Player card opacity ---------------------------------------------------

    private val _playerOpacity = MutableStateFlow(prefs.floatOr(KEY_PLAYER_OPACITY, DEFAULT_PLAYER_OPACITY).coerceIn(0f, 1f))
    val playerOpacity: StateFlow<Float> = _playerOpacity.asStateFlow()

    fun setPlayerOpacity(value: Float) {
        val clamped = unitFloat(value, DEFAULT_PLAYER_OPACITY)
        prefs.edit().putFloat(KEY_PLAYER_OPACITY, clamped).apply()
        _playerOpacity.value = clamped
    }

    // --- Custom background (personalization) ----------------------------------

    private val _customBgEnabled = MutableStateFlow(backgroundRepository.isEnabled())
    val customBgEnabled: StateFlow<Boolean> = _customBgEnabled.asStateFlow()

    private val _customBgUri = MutableStateFlow<Uri?>(backgroundRepository.uri())
    val customBgUri: StateFlow<Uri?> = _customBgUri.asStateFlow()

    private val _customBgScrim = MutableStateFlow(backgroundRepository.scrim())
    val customBgScrim: StateFlow<Float> = _customBgScrim.asStateFlow()

    // When a picked image yields a matching accent, this holds it so the UI can
    // ask "load a matching theme?". Null = no pending prompt.
    private val _pendingPaletteAccent = MutableStateFlow<Color?>(null)
    val pendingPaletteAccent: StateFlow<Color?> = _pendingPaletteAccent.asStateFlow()
    private val backgroundPalette = com.nomesame.musicmonster.state.BackgroundPaletteController(
        viewModelScope, paletteEngine::accentFrom) { _pendingPaletteAccent.value = it }

    fun setCustomBgEnabled(enabled: Boolean) {
        backgroundRepository.setEnabled(enabled)
        _customBgEnabled.value = enabled
    }

    fun setCustomBgScrim(value: Float) {
        backgroundRepository.setScrim(value)
        _customBgScrim.value = backgroundRepository.scrim()
    }

    /**
     * Called after the user picked a background image (URI already granted a
     * persistable read permission by the Activity). Persists + enables it, then
     * extracts a matching accent off-thread and, if found, raises the prompt.
     */
    fun onCustomBackgroundPicked(uri: Uri) {
        backgroundRepository.setUri(uri)
        _customBgUri.value = uri
        setCustomBgEnabled(true)
        backgroundPalette.picked(uri)
    }

    /** Drops the user's picked image and falls back to the bundled default. */
    fun resetCustomBackground() {
        backgroundRepository.setUri(null)
        _customBgUri.value = null
        backgroundPalette.reset()
    }

    /** User accepted the matching-theme prompt. */
    fun applyPendingPalette() {
        _pendingPaletteAccent.value?.let { setAccentColor(it) }
        backgroundPalette.reset()
    }

    /** User declined the matching-theme prompt. */
    fun dismissPendingPalette() {
        backgroundPalette.reset()
    }

    /** Wires the equalizer to audio-session changes and starts the controller. */
    fun connectPlayback() {
        if (connected) return
        connected = true
        playbackConnection.onAudioSession = equalizerController::setupForSession
        playbackConnection.connect(
            tokenProvider = { MusicService.sessionToken },
            onUnavailable = {
                // Session never became available (e.g. audio permission
                // denied): mark the connection ready so the UI does not spin
                // forever. The user can still pick a folder (SAF) to play.
                _playbackUnavailable.value = true
            }
        )
    }

    /**
     * Loads the library off the main thread. A MediaStore query or a recursive
     * SAF walk is unbounded work: on a large library or slow storage doing it
     * inline froze the UI (and, past 5s, produced an ANR) — a failure mode that
     * only ever showed up on other people's devices.
     */
    fun loadSongs() {
        libraryLoader.refresh()
    }

    internal fun applyLibrarySongs(loaded: List<Song>, complete: Boolean = true) {
        _songs.value = loaded
        libraryCatalog = libraryCatalog.copy(songs = loaded)
        library.update(libraryCatalog)
        if (complete) {
            _libraryExclusions.value = songReferences.libraryExclusions()
            songSelection.retain(loaded.map { it.id })
        }
    }

    fun loadPlaylists() {
        val loaded = playlistRepository.load() ?: return
        playlists.clear()
        playlists.addAll(loaded.playlists)
        playlistSequence = loaded.nextSequence
    }

    fun savePlaylists() {
        playlistRepository.save(playlists)
    }

    fun exportPlaylists(uri: Uri) {
        // File I/O through a SAF provider can block for seconds (cloud-backed
        // providers especially); keep it off the UI thread.
        val snapshot = playlists.map { playlist ->
            Playlist(playlist.id, playlist.name, mutableStateListOf<String>().apply { addAll(playlist.songIds) })
        }
        viewModelScope.launch {
            val exported = withContext(Dispatchers.IO) { playlistRepository.export(uri, snapshot) }
            reportPlaylistTransfer(if (exported) PlaylistTransferOutcome.EXPORT_SUCCEEDED
                else PlaylistTransferOutcome.EXPORT_FAILED)
        }
    }

    fun importPlaylists(uri: Uri) {
        viewModelScope.launch {
            // Read on IO, merge on main: importInto mutates the SnapshotStateList
            // the UI observes, and snapshot state must be written from one thread.
            val read = withContext(Dispatchers.IO) { playlistRepository.readForImport(uri) }
            val outcome = when (read) {
                PlaylistRepository.ImportRead.Unreadable -> PlaylistTransferOutcome.IMPORT_UNREADABLE
                PlaylistRepository.ImportRead.TooLarge -> PlaylistTransferOutcome.IMPORT_TOO_LARGE
                is PlaylistRepository.ImportRead.Text -> {
                    val result = playlistRepository.importWithResult(read.value, playlists, playlistSequence)
                    if (result == null) PlaylistTransferOutcome.IMPORT_INVALID
                    else {
                        playlistSequence = result.nextSequence
                        if (result.changed) savePlaylists()
                        when {
                            !result.hasRecords -> PlaylistTransferOutcome.IMPORT_EMPTY
                            !result.changed -> PlaylistTransferOutcome.IMPORT_UNCHANGED
                            else -> PlaylistTransferOutcome.IMPORT_SUCCEEDED
                        }
                    }
                }
            }
            reportPlaylistTransfer(outcome)
        }
    }

    fun saveLibraryTreeUri(uri: Uri) {
        prefs.edit().putString("library_tree_uri", uri.toString()).apply()
    }

    /** The persisted SAF library folder, or null when the library is MediaStore. */
    fun libraryTreeUri(): Uri? = runCatching {
        prefs.stringOr("library_tree_uri", null)?.let(Uri::parse)
    }.getOrNull()

    fun nextUpSong(songs: List<Song>, currentId: String?): Song? = MusicLogic.nextUpSong(songs, currentId)

    fun createPlaylist(name: String, initialSong: Song?): Playlist =
        createPlaylistWithSongs(name, listOfNotNull(initialSong?.id))

    private fun createPlaylistWithSongs(name: String, ids: List<String>): Playlist {
        val available = PlaylistCodec.nextSequence(playlists.map { it.id }, playlistSequence)
        playlistSequence = if (available == Int.MAX_VALUE) 0 else available + 1
        val playlist = Playlist(
            id = "playlist_$available",
            name = name.trim(),
            songIds = mutableStateListOf()
        )
        playlist.songIds.addAll(ids.distinct())
        playlists.add(playlist)
        savePlaylists()
        return playlist
    }

    fun createPlaylistFromSelection(name: String): Boolean {
        val ids = songSelection.state.value.newestFirst(songs.value.map { it.id })
        if (name.isBlank() || ids.isEmpty()) return false
        createPlaylistWithSongs(name, ids)
        songSelection.finish()
        return true
    }

    fun addSelectionToPlaylist(playlist: Playlist): Boolean {
        if (playlists.none { it === playlist }) return false
        val selection = songSelection.state.value
        if (!selection.active || (selection.targetPlaylistId != null && selection.targetPlaylistId != playlist.id)) return false
        val ids = selection.newestFirst(songs.value.map { it.id })
        if (ids.isEmpty()) return false
        playlist.songIds.addAll(0, ids)
        savePlaylists()
        songSelection.finish()
        return true
    }

    fun startPlaylistSelection(playlist: Playlist): Boolean {
        if (playlists.none { it === playlist }) return false
        songSelection.forPlaylist(playlist.id)
        return true
    }

    fun addSongToPlaylist(playlist: Playlist, song: Song) {
        playlist.songIds.add(0, song.id)
        savePlaylists()
    }

    fun movePlaylistSong(playlist: Playlist, expectedOrder: List<String>, from: Int, to: Int) {
        if (playlists.none { it === playlist }) return
        val ids = playlist.songIds
        if (from == to || from !in ids.indices || to !in ids.indices || ids.toList() != expectedOrder) return
        Snapshot.withMutableSnapshot {
            ids.add(to, ids.removeAt(from))
        }
        savePlaylists()
    }

    /**
     * Starts (or sends a command to) the foreground playback service.
     *
     * On API 26+ the service is a foreground service, so any intent targeting it
     * must use startForegroundService: plain startService() from the background
     * throws ForegroundServiceStartNotAllowedException on API 34+ when the
     * service isn't already the foreground. startForegroundService is legal both
     * when the service is freshly created and when it is already running —
     * MusicService.onCreate always calls startForeground(Notification) promptly,
     * satisfying the framework's 5s deadline either way.
     */
    private fun startPlaybackService(intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            app.startForegroundService(intent)
        } else {
            app.startService(intent)
        }
    }

    fun startMusicService() {
        val intent = Intent(app, MusicService::class.java)
        if (!serviceStarted) {
            startPlaybackService(intent)
            serviceStarted = true
        } else {
            intent.action = MusicService.ACTION_RELOAD_LIBRARY
            startPlaybackService(intent)
        }
    }

    fun playPlaylist(playlist: Playlist, startId: String, startIndex: Int? = null) {
        val intent = Intent(app, MusicService::class.java).apply {
            action = MusicService.ACTION_PLAY_PLAYLIST
            putStringArrayListExtra(
                MusicService.EXTRA_PLAYLIST_IDS,
                ArrayList(playlist.songIds)
            )
            putExtra(MusicService.EXTRA_PLAYLIST_START_ID, startId)
            if (startIndex != null) putExtra(MusicService.EXTRA_PLAYLIST_START_INDEX, startIndex)
        }
        startPlaybackService(intent)
    }

    fun startSleepTimer(durationMs: Long, fadeMs: Long) {
        if (durationMs <= 0L) return
        val intent = Intent(app, MusicService::class.java).apply {
            action = MusicService.ACTION_SET_SLEEP_TIMER
            putExtra(MusicService.EXTRA_SLEEP_MS, durationMs)
            putExtra(MusicService.EXTRA_FADE_MS, fadeMs)
        }
        startPlaybackService(intent)
    }

    fun cancelSleepTimer() {
        val intent = Intent(app, MusicService::class.java).apply {
            action = MusicService.ACTION_CANCEL_SLEEP_TIMER
        }
        startPlaybackService(intent)
    }

    /**
     * Equalizer and BassBoost are native AudioEffect handles — a limited,
     * process-wide resource on many OEM audio HALs. Nothing else releases them
     * when the app goes away, so do it here.
     */
    override fun onCleared() {
        backgroundPalette.reset()
        artworkCrop.close()
        playbackConnection.disconnect()
        equalizerController.setupForSession(0)
        super.onCleared()
    }

    companion object {
        private const val KEY_PLAYER_OPACITY = "player_opacity"
        private const val DEFAULT_PLAYER_OPACITY = 0.3f
    }
}
