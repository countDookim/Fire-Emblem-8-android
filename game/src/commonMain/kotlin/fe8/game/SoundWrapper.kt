package fe8.game

import gba.audio.M4aCommands
import gba.audio.M4aPlayer
import gba.audio.M4aSound
import gbafe.core.math.Interpolate
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.yield

/**
 * FE8's sound wrapper (decomp `src/soundwrapper.c`): the BGM state `gSoundSt` and the calls the
 * game makes to start songs and fade them out. [sound] is null without sound data: the state is
 * still kept, but no m4a call is made. Player arguments are `gMPlayTable` indices (-1: none, the
 * song's own player).
 */
public class SoundWrapper(
    /** Proc engine (the delayed song start runs on proc tree 3). */
    private val engine: ProcEngine,
    /** The m4a state, or null. */
    public val sound: M4aSound?,
    /** `gPlaySt.config` (see [GameControl.CONFIG_DISABLE_BGM]). */
    private val config: () -> Int,
) {
    /**
     * Hook invoked from [playSong] for songs `< 128` (`UnlockSoundRoomSong(NULL, song)`).
     * Not yet wired to [fe8.game.save.BmSaveLib.unlockSoundRoomSong] in `Fe8Boot` (pending
     * `EP-d2-w`).
     */
    public var onUnlockSoundRoomSong: (Int) -> Unit = {}

    /** `gSoundSt.unk2`: overridden BGM song ID saved by [overrideBgm]. */
    public var overrideSongId: Int = 0
        private set

    /** `gSoundSt.songId`. */
    public var songId: Int = 0
        private set

    /**
     * Returns `gSoundSt.songId`.
     *
     * Ported from src/soundwrapper.c: GetCurrentBgmSong
     */
    public fun getCurrentBgmSong(): Int = songId

    /** `gSoundSt.is_song_playing`. */
    public var isSongPlaying: Boolean = false
        private set

    /** `gSoundSt.unk7`. */
    public var unk7: Int = 0
        private set

    /** `gSoundSt.maxChannels` (s8). */
    public var maxChannels: Int = 0
        private set

    /**
     * Restores `gSoundSt` fields (`songId`, `isSongPlaying`, `unk7`, `maxChannels`) from a
     * capture snapshot so differential tests can seed exact entry state.
     */
    public fun seedSoundState(
        songId: Int,
        isSongPlaying: Boolean,
        unk7: Int,
        maxChannels: Int,
        overrideSongId: Int = 0,
    ) {
        this.overrideSongId = overrideSongId and 0xFFFF
        this.songId = songId and 0xFFFF
        this.isSongPlaying = isSongPlaying
        this.unk7 = unk7.toByte().toInt()
        this.maxChannels = maxChannels.toByte().toInt()
    }

    /** `sMusicProc1` (fade in) / `sMusicProc2` (volume change); not started by a ported caller. */
    private var musicProc1: Proc? = null
    private var musicProc2: Proc? = null

    /** `struct MusicProc` fields of the delayed start. */
    private class DelayState {
        var songId = 0
        var delayCounter = 0
        var player = -1
    }

    /** `gMusicProc3Script`: [startSongDelayed]'s proc. */
    public val delayedSongScript: ProcScript = ProcScript(
        "gMusicProc3Script",
        listOf(repeat(ProcFunc { delaySongOnLoop(it) }), end()),
        newState = { DelayState() },
    )

    /** `struct MusicProc` fields of the volume change. */
    private class VolumeState {
        var initVolume = 0
        var endVolume = 0
        var clock = 0
        var timeEnd = 0
    }

    /** `sMusicProc2Script`: [startBgmVolumeChange]'s proc. */
    public val bgmVolumeChangeScript: ProcScript = ProcScript(
        "sMusicProc2Script",
        listOf(yield(), repeat(ProcFunc { musicVcOnLoop(it) }), end()),
        newState = { VolumeState() },
    )

    /**
     * The `struct MusicProc` fields of the running volume-change proc ([startBgmVolumeChange]'s),
     * or null when none runs (observation point for tests).
     */
    public val bgmVolumeChange: BgmVolumeChange?
        get() = engine.find(bgmVolumeChangeScript)?.let { p ->
            val v = p.state as VolumeState
            BgmVolumeChange(v.initVolume, v.endVolume, v.clock, v.timeEnd)
        }

    /** A snapshot of the volume-change proc: `vc_init_volume`, `vc_end_volume`, clock, time. */
    public data class BgmVolumeChange(
        /** `vc_init_volume`. */
        val initVolume: Int,
        /** `vc_end_volume`. */
        val endVolume: Int,
        /** `vc_clock`: frames run. */
        val clock: Int,
        /** `vc_time_end`: frames of the ramp. */
        val timeEnd: Int,
    )

    private val bgm1: M4aPlayer? get() = sound?.players?.get(BGM1)
    private val bgm2: M4aPlayer? get() = sound?.players?.get(BGM2)

    /**
     * `Sound_FadeOutBGM`: breaks the fade-in / volume-change procs, fades BGM1 and BGM2 out at
     * [speed] (negative: 6) and marks no song playing.
     *
     * Ported from src/soundwrapper.c: Sound_FadeOutBGM
     */
    public fun fadeOutBgm(speed: Int) {
        val fadeSpeed = if (speed < 0) 6 else speed
        musicProc1?.let { engine.breakProc(it) }
        musicProc1 = null
        musicProc2?.let { engine.breakProc(it) }
        musicProc2 = null
        bgm1?.let { M4aCommands.fadeOut(it, fadeSpeed) }
        bgm2?.let { M4aCommands.fadeOut(it, fadeSpeed) }
        isSongPlaying = false
    }

    /**
     * `Sound_SetBGMVolume` (despite the name it sets SE1..SE7's volume):
     * `m4aMPlayVolumeControl` of all tracks to [volume].
     *
     * Transcribed from src/soundwrapper.c: Sound_SetBGMVolume (not verified: SE track volX
     * not in watch)
     */
    public fun setBgmVolume(volume: Int) {
        val players = sound?.players ?: return
        for (idx in SE1_SYS1..SE7_EVT) {
            if (idx < players.size) M4aCommands.volumeControl(players[idx], 0xFFFF, volume)
        }
    }

    /**
     * `OverrideBgm`: saves [songId] into [overrideSongId] (`gSoundSt.unk2`), temporarily fades
     * out `BGM2` when `unk7 == 0`, clears [isSongPlaying]/[unk7], and starts [songId] on
     * `BGM1` after 32 frames when non-zero.
     *
     * Ported from src/soundwrapper.c: OverrideBgm
     */
    public fun overrideBgm(newSongId: Int) {
        if (config() and GameControl.CONFIG_DISABLE_BGM != 0) return
        overrideSongId = songId
        if (unk7 == 0) bgm2?.let { M4aCommands.fadeOutTemporarily(it, 3) }
        isSongPlaying = false
        unk7 = 0
        if (newSongId != 0) startSongDelayed(newSongId, 32, BGM1)
    }

    /**
     * `RestoreBgm`: fades out `BGM1`, fades in `BGM2`, and restores [overrideSongId] to
     * [songId] when BGM is enabled and [overrideSongId] is non-zero.
     *
     * Ported from src/soundwrapper.c: RestoreBgm
     */
    public fun restoreBgm() {
        if (config() and GameControl.CONFIG_DISABLE_BGM != 0 || overrideSongId == 0) return
        bgm1?.let { M4aCommands.fadeOut(it, 3) }
        bgm2?.let { M4aCommands.fadeIn(it, 6) }
        isSongPlaying = true
        unk7 = 0
        songId = overrideSongId
        overrideSongId = 0
    }

    /**
     * `MakeBgmOverridePersist`: commits [overrideSongId] to [songId] and clears
     * [overrideSongId] when BGM is enabled.
     *
     * Transcribed from src/soundwrapper.c: MakeBgmOverridePersist (not verified: path not
     * entered in BA-cap1)
     */
    public fun makeBgmOverridePersist() {
        if (config() and GameControl.CONFIG_DISABLE_BGM != 0) return
        songId = overrideSongId
        overrideSongId = 0
    }

    /**
     * `Sound_SetSEVolume` (despite the name it sets BGM1's and BGM2's volume):
     * `m4aMPlayVolumeControl` of all tracks to [volume].
     *
     * Ported from src/soundwrapper.c: Sound_SetSEVolume
     */
    public fun setSeVolume(volume: Int) {
        bgm1?.let { M4aCommands.volumeControl(it, 0xFFFF, volume) }
        bgm2?.let { M4aCommands.volumeControl(it, 0xFFFF, volume) }
    }

    /**
     * `StartBgmVolumeChange`: starts a proc (blocking [parent], else in tree 3) that ramps the BGM
     * volume from [volume] to [end] over [time] frames, and sets [volume] (at least 1) now.
     *
     * Ported from src/soundwrapper.c: StartBgmVolumeChange
     */
    public fun startBgmVolumeChange(volume: Int, end: Int, time: Int, parent: Proc?) {
        val proc = (if (parent != null) engine.startBlocking(bgmVolumeChangeScript, parent)
        else engine.start(bgmVolumeChangeScript, 3)) ?: return
        val volumeState = proc.state as VolumeState
        volumeState.initVolume = volume
        volumeState.endVolume = end
        volumeState.clock = 0
        volumeState.timeEnd = time
        setSeVolume(if (volume == 0) 1 else volume)
        musicProc2 = proc
    }

    /**
     * `MusicVc_OnLoop`: sets the interpolated volume; at the end stops the song (end volume 0) or
     * marks it playing, and ends. (The C also clears `gSoundSt.unk2` when stopping; the override
     * song slot is not modelled.)
     *
     * Ported from src/soundwrapper.c: MusicVc_OnLoop
     */
    public fun musicVcOnLoop(proc: Proc) {
        val volumeState = proc.state as VolumeState
        setSeVolume(
            Interpolate.interpolate(
                Interpolate.RSQUARE, volumeState.initVolume, volumeState.endVolume,
                volumeState.clock++, volumeState.timeEnd,
            ),
        )
        if (volumeState.clock >= volumeState.timeEnd) {
            if (volumeState.endVolume == 0) {
                sound?.songNumStop(songId)
                isSongPlaying = false
                songId = 0
            } else {
                isSongPlaying = true
            }
            engine.breakProc(proc) // the script's END command ends it on the next frame
            musicProc2 = null
        }
    }

    /**
     * `StartBgmCore`: marks [song] playing, starts it ([playSong]) and resets BGM1/BGM2's starting
     * tracks at once (`m4aMPlayImmInit`).
     *
     * Ported from src/soundwrapper.c: StartBgmCore
     */
    public fun startBgmCore(song: Int, player: Int) {
        isSongPlaying = true
        unk7 = 0
        songId = song and 0xFFFF
        playSong(song, player)
        val soundState = sound ?: return
        soundState.sequencer.immInit(soundState.players[BGM1])
        soundState.sequencer.immInit(soundState.players[BGM2])
    }

    /**
     * Ends every running delayed-song proc (`gMusicProc3Script`).
     *
     * Transcribed from src/soundwrapper.c: DeleteAll6CWaitMusicRelated (not verified:
     * `gMusicProc3Script` not running in `ram_trace_bgm_proc_cancel`)
     */
    public fun deleteAll6CWaitMusicRelated() {
        engine.endEach(delayedSongScript)
    }

    /**
     * `StartOrChangeBgm`: nothing if [song] already plays; unless BGM is disabled, ends pending
     * delayed starts, then either fades the current song out at [speed] and starts [song]
     * `speed * 16` frames later, or starts it at once.
     *
     * Partially ported from src/soundwrapper.c: StartOrChangeBgm (unexercised: BGM-disabled
     * config return and song-change fade-out/delayed-start branch)
     */
    public fun startOrChangeBgm(song: Int, speed: Int, player: Int) {
        if (isSongPlaying && getCurrentBgmSong() == song) return
        if (config() and GameControl.CONFIG_DISABLE_BGM != 0) return
        deleteAll6CWaitMusicRelated()
        if (isSongPlaying) {
            fadeOutBgm(speed)
            startSongDelayed(song, speed * 16, player)
        } else {
            startBgmCore(song, player)
        }
    }

    /**
     * `StartBgm`: [startOrChangeBgm] with speed 3. Verified against `ram_trace_bgm_start`
     * (`f1151` new song from silence, `f1172` same song no-op).
     *
     * Partially ported from src/soundwrapper.c: StartBgm (unexercised: song-change branch)
     */
    public fun startBgm(song: Int, player: Int): Unit = startOrChangeBgm(song, 3, player)

    /**
     * `StartBgmExt`: [startOrChangeBgm].
     *
     * Ported from src/soundwrapper.c: StartBgmExt
     */
    public fun startBgmExt(song: Int, speed: Int, player: Int): Unit =
        startOrChangeBgm(song, speed, player)

    /**
     * `StartSongDelayed`: unless BGM is disabled, starts a tree-3 proc that plays [song] after
     * [delay] more frames.
     *
     * Ported from src/soundwrapper.c: StartSongDelayed (the BGM-disabled return is not traced)
     */
    public fun startSongDelayed(song: Int, delay: Int, player: Int) {
        if (config() and GameControl.CONFIG_DISABLE_BGM != 0) return
        val delayState = engine.start(delayedSongScript, 3).state as DelayState
        delayState.delayCounter = delay.toShort().toInt()
        delayState.songId = song.toShort().toInt()
        delayState.player = player
    }

    /**
     * `DelaySong_OnLoop`: counts down; below 0 marks the song playing, plays it and ends.
     *
     * Ported from src/soundwrapper.c: DelaySong_OnLoop
     */
    public fun delaySongOnLoop(proc: Proc) {
        val delayState = proc.state as DelayState
        delayState.delayCounter = (delayState.delayCounter - 1).toShort().toInt()
        if (delayState.delayCounter < 0) {
            isSongPlaying = true
            songId = delayState.songId and 0xFFFF
            playSong(delayState.songId, delayState.player)
            engine.end(proc)
        }
    }

    /**
     * `PlaySong`: for songs below 128 sets the channel count ([setChannelsForSong]; the sound
     * room unlock, `UnlockSoundRoomSong`, is save data and not modelled), then starts the song
     * on [player] (`MPlayStart`) or on its own player (`m4aSongNumStart`).
     *
     * Partially ported from src/soundwrapper.c: PlaySong
     */
    public fun playSong(song: Int, player: Int) {
        if (song < 128) {
            onUnlockSoundRoomSong(song)
            setChannelsForSong(song)
        }
        val soundState = sound ?: return
        if (player >= 0) {
            val header = soundState.songs.header(song and 0xFFFF)
            soundState.sequencer.start(soundState.players[player], header)
        } else {
            soundState.songNumStart(song)
        }
    }

    /**
     * `PlaySoundEffect` (macro in `include/soundwrapper.h`): `m4aSongNumStart` unless sound effects
     * are disabled.
     */
    public fun playSoundEffect(song: Int) {
        if (config() and GameControl.CONFIG_DISABLE_SOUND_EFFECTS != 0) return
        sound?.songNumStart(song)
    }

    /**
     * `m4aMPlayImmInit` and `m4aMPlayPanpotControl`: restarts the tracks of the player of [song]
     * at once and moves all of them to [pan] (negative is left).
     */
    internal fun panSong(song: Int, pan: Int) {
        val m4a = sound ?: return
        val player = m4a.players[m4a.songs.player(song and 0xFFFF)]
        m4a.sequencer.immInit(player)
        m4a.sequencer.panpotControl(player, 0xFFFF, pan)
    }

    /**
     * `Sound_SetDefaultMaxNumChannels`: 7 channels, `maxChannels` = -1.
     *
     * Ported from src/soundwrapper.c: Sound_SetDefaultMaxNumChannels
     */
    public fun setDefaultMaxNumChannels() {
        setMaxNumChannels(7)
        maxChannels = -1
    }

    /**
     * `Sound_SetMaxNumChannels`: `m4aSoundMode(maxchn << 8)`.
     *
     * Ported from src/soundwrapper.c: Sound_SetMaxNumChannels
     */
    public fun setMaxNumChannels(maxchn: Int) {
        maxChannels = maxchn.toByte().toInt()
        sound?.info?.soundMode(maxchn shl 8)
    }

    /**
     * `sub_80028FC`: [song]s in [EIGHT_CHANNEL_SONGS] (below 128 only, see [playSong]) get 8 m4a
     * channels, every other song the default 7.
     *
     * Ported from src/soundwrapper.c: sub_80028FC
     */
    public fun setChannelsForSong(song: Int) {
        if (song in EIGHT_CHANNEL_SONGS) {
            if (maxChannels != 8) setMaxNumChannels(8)
        } else if (maxChannels != -1) {
            setDefaultMaxNumChannels()
        }
    }

    /** Player indices and song ids. */
    public companion object {
        /** `gMPlayInfo_BGM1`. */
        public const val BGM1: Int = 0

        /** `gMPlayInfo_BGM2`. */
        public const val BGM2: Int = 1

        /** `gMPlayInfo_SE1_SYS1`. */
        public const val SE1_SYS1: Int = 2

        /** `gMPlayInfo_SE7_EVT`. */
        public const val SE7_EVT: Int = 8

        /** `SONG_THE_VALIANT`: the op anim BGM (`SetupOpAnimWorldMapfx`). */
        public const val SONG_THE_VALIANT: Int = 0x01

        /** `SONG_MAIN_THEME_EXT`. */
        public const val SONG_MAIN_THEME_EXT: Int = 0x02

        /** `SONG_MAIN_THEME`. */
        public const val SONG_MAIN_THEME: Int = 0x43

        /** `SONG_6D`: sound effect when A or Start is pressed on the title screen. */
        public const val SONG_6D: Int = 0x6D

        /** `SONG_317`: sound effect when the title's main screen is set up. */
        public const val SONG_317: Int = 0x317

        /**
         * `sub_80028FC`'s 8-channel songs: `SONG_THE_VALIANT`, `SONG_MAIN_THEME_EXT`,
         * `SONG_RECORDS` (0x40), `SONG_FLY_WITH_THE_BREEZE` (0x42), `SONG_MAIN_THEME`,
         * `SONG_BGM_ED_STAFF_2` (0x56) and `SONG_74` (0x74, the exp bar sound).
         */
        private val EIGHT_CHANNEL_SONGS: Set<Int> = setOf(0x01, 0x02, 0x42, 0x43, 0x40, 0x56, 0x74)
    }
}
