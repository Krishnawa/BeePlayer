set -e
mkdir -p /tmp/phone /tmp/share/Lofi; cd /tmp/phone
song(){ # file title artist album rate fmt secs freq
 ffmpeg -v error -y -f lavfi -i "sine=$8:r=$5:d=$7,volume=0.25[a];sine=$((${8%.*}*3/2)):r=$5:d=$7,volume=0.15[b];aevalsrc='0.5*exp(-mod(t,0.6)*14)*sin(2*PI*70*t)':s=$5:d=$7[c];anoisesrc=r=$5:d=$7:a=0.03:c=pink[d];[a][b][c][d]amix=4:normalize=0" -ac 2 -ar $5 -c:a $6 -metadata title="$2" -metadata artist="$3" -metadata album="$4" $9 "$1"; }
convert -size 600x600 plasma:orange-purple -blur 0x6 c1.png; convert -size 600x600 plasma:teal-navy -blur 0x6 c2.png
song a.wav x x x 192000 pcm_s24le 60 220
flac -s -f a.wav -T TITLE="Honey Light" -T ARTIST="Test Artist" -T ALBUM="Golden" --picture=c1.png -T "LYRICS=$(printf '[00:01.00]तुम ही हो\n[00:06.00]मेरी सुबह तुम ही हो\n[00:12.00]आज आसमान नीला है\n[00:18.00]मेरा दिल खुश है\n[00:24.00]बारिश हो रही है')" -o honey.flac
song b.wav x x x 192000 pcm_s24le 12 330
flac -s -f b.wav -T TITLE="Second Song" -T ARTIST="Test Artist" -T ALBUM="Golden" --picture=c1.png -o second.flac
song tumhiho.flac "Tum Hi Ho" "Arijit Singh" "Aashiqui 2" 44100 flac 262 262
song calm.mp3 "Quiet Lake" "Mellow Band" "Water" 44100 libmp3lame 50 196 "-b:a 320k"
song dolby.eac3 "Dolby" "Dolby" "Dolby" 48000 eac3 20 300
rm -f a.wav b.wav
convert -delay 12 -size 400x400 xc:red xc:orange xc:yellow xc:green xc:blue anim.gif
cd /tmp/share; song n.wav x x x 96000 pcm_s24le 40 247
flac -s -f n.wav -T TITLE="From The Server" -T ARTIST="Net Artist" -T ALBUM="Homelab" --picture=/tmp/phone/c2.png -o server.flac; rm n.wav
song Lofi/two.flac "Server Two" "Net Artist" "Homelab" 44100 flac 30 294
printf '[00:01.00]Lyrics beside the song\n[00:10.00]Second line\n' > server.lrc
sudo tee /etc/samba/smb.conf >/dev/null <<'C'
[global]
server min protocol = SMB2
map to guest = never
[Music]
path = /tmp/share
read only = yes
C
sudo useradd -M bee || true; printf 'honey1\nhoney1\n' | sudo smbpasswd -s -a bee; sudo chmod -R a+rX /tmp/share; sudo systemctl restart smbd
cd /tmp; set +e; W=$(apt-cache search --names-only 'wesnoth-1.*-music' | cut -d' ' -f1 | head -1); echo "## package $W"
apt-get download -q $W >/dev/null || (curl -sL -o wesnoth-1.16-music.deb http://archive.ubuntu.com/ubuntu/pool/universe/w/wesnoth-1.16/$(curl -s http://archive.ubuntu.com/ubuntu/pool/universe/w/wesnoth-1.16/ | grep -o 'wesnoth-1.16-music_[^"]*all.deb' | head -1))
for d in wesnoth-1*.deb; do dpkg-deb -x $d /tmp/w; done; mkdir -p /tmp/phone/w
for n in sad love_theme transience silvan_sanctuary frantic-old northerners northern_mountains battle-epic main_menu suspense wanderer knolls loyalists; do cp $(find /tmp/w -name $n.ogg) /tmp/phone/w/; done; ls /tmp/phone/w | wc -l; true
