"""Development only. Run from the mod directory to refresh the 440 Hz fixtures."""
from pathlib import Path
import subprocess

dest = Path('src/smoke/resources')
dest.mkdir(exist_ok=True)
for name, hz, channels, codec in [
    ('tail.m4a',44100,1,'aac -b:a 48k'),
    ('fast.m4a',48000,2,'aac -b:a 64k -movflags +faststart'),
    ('dash.mp4',44100,2,'aac -b:a 64k -movflags frag_keyframe+empty_moov+default_base_moof -frag_duration 700000'),
    ('opus.ogg',48000,1,'libopus -b:a 32k'),
    ('opus.webm',48000,2,'libopus -b:a 48k'),
    ('lossless.flac',44100,1,'flac'),
    ('high.flac',48000,2,'flac -sample_fmt s32'),
    ('surround.ogg',48000,6,'libopus -b:a 96k -af pan=5.1|FL=c0|FR=c0|FC=c0|LFE=c0|BL=c0|BR=c0'),
    ('surround.m4a',48000,6,'aac -b:a 128k -af pan=5.1|FL=c0|FR=c0|FC=c0|LFE=c0|BL=c0|BR=c0'),
    ('surround.flac',48000,6,'flac -af pan=5.1|FL=c0|FR=c0|FC=c0|LFE=c0|BL=c0|BR=c0'),
    ('mono.aiff',48000,1,'pcm_s16be'),
    ('pcm.aiff',44100,2,'pcm_s16be'),
    ('vorbis.ogg',44100,1,'libvorbis'),
    ('native.mp3',44100,1,'libmp3lame'),
    ('native.wav',44100,1,'pcm_s16le'),
]:
    subprocess.run([r'C:\Program Files\ffmpeg\bin\ffmpeg.exe','-v','error','-y','-f','lavfi','-i',
                    f'sine=440:r={hz}:d=3','-ac',str(channels),'-c:a',*codec.split(),dest/name],check=True)

# Convert the mono PCM header to uncompressed AIFF-C, including FVER and compression name.
import struct
mono = dest/'mono.aiff'
data = mono.read_bytes()
body = (b'AIFCFVER'+struct.pack('>II',4,0xA2805140)+b'COMM'+struct.pack('>I',24)
        +data[20:38]+b'NONE\0\0'+data[38:])
(dest/'mono.aifc').write_bytes(b'FORM'+struct.pack('>I',len(body))+body)
mono.unlink()
