# BeePlayer

A hi-res music player for Android 12 and newer, with its own sound engine, BeeCore.

## What it does
- **BeePure** plays songs untouched. With a USB DAC on Android 14 or newer it asks Android for bit-perfect output, if the phone's maker supports it. **BeeRich** adds a 10-band parametric equalizer, bass, treble, warmth, stereo width, crossfeed, a tube amplifier, live lo-fi with 8 drum patterns, nature sounds and noise, 3D sound, automatic volume and a limiter, all in 64-bit at the song's own sample rate.
- **Live quality** shows bitrate, sample rate, the bits really in use, frequencies, levels, clipping and the path to your ears.
- **Formats:** FLAC, WAV and DSD (.dsf, uncompressed .dff) with BeeCore's own decoders. MP3, AAC, Opus, Vorbis, ALAC, AC-3 and E-AC-3 use the phone's decoders, and not every phone has the last three.
- **Network folders** play from a Windows, NAS or Linux share (SMB 2 or 3). The current and next songs are saved on the phone, so a dropped network does not stop the music.
- **Lyrics** come from your .lrc file, the song, or LRCLIB. Malayalam stays in Malayalam. Other Indian languages show large English letters first, then the original words, then the English meaning.
- **Moods, stats and Bee Flow** learn from your library and your listening. BeeEar, an AI model (YAMNet by Google, Apache 2.0), listens to the songs on the phone. Nothing is uploaded.
- **Lyric cards** turn chosen lines into a picture for a WhatsApp status or an Instagram story.
- **Phone folders:** WhatsApp and Telegram audio, voice notes, recordings and ringtones stay out of the library. Choose folders yourself in Settings, or hold a song to hide it or its folder.
- **Android Auto** shows moods, recent songs, albums and artists, and takes voice requests.
- **Floating bar** keeps big, glove-friendly play, next and volume buttons on top of other apps, such as Google Maps. Turn it on in Settings. If Android 15 blocks the permission, open the phone's app info for BeePlayer, tap the three dots and choose **Allow restricted settings**.

## Install
Download the newest APK from [Releases](../../releases). The app checks there each time it opens and offers updates.

BeePlayer installs next to Lumen Player. You can remove the old app.

### Android Auto
Android Auto hides apps that do not come from the Play Store. To show BeePlayer: open Android Auto settings on the phone, tap **Version** ten times, open the three-dot menu, choose **Developer settings** and turn on **Unknown sources**. Then connect to the car again.

## Release an update
1. Raise `version` in `app/build.gradle.kts`.
2. Merge to `main`. GitHub Actions builds, signs and publishes the release.

This needs the repository secret `BEE_SIGNING`: the release key (`release.p12`) in base64. Keep a copy of that key. Phones refuse an update signed with any other key.

## First time with a USB DAC
1. Take your headphones off and set the volume low.
2. Plug in the DAC. Android asks whether to open BeePlayer, and BeePlayer asks how to play.
3. Open **Live quality**. "Bit-perfect" means Android accepted the direct path. If your DAC shows its sample rate, compare it with the song.
4. In bit-perfect mode the volume buttons may work differently.

## What goes online
- LRCLIB receives a song's title, artist, album and length, to find lyrics.
- MusicBrainz and the Cover Art Archive receive the album and artist, to find a missing cover.
- GitHub is asked for the newest release.
- Google's ML Kit downloads a dictionary for each language it translates, and may send Google usage data. Lyrics are translated on the phone.

The first two can be turned off in Settings. Listening history and server passwords stay on the phone.

## Not included
Its own USB driver for phones without Android's bit-perfect path, DST-compressed DFF, and native DSD output.

## Build
JDK 17 and Gradle 8.9: `gradle :app:assembleRelease`. Without a release key, the build uses the debug key.
