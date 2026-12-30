def host(c): print("## host",sp.run(c,shell=True,capture_output=True,text=True))
tap("Network"); tap("Add a network folder"); typ("Server address","10.0.2.2"); typ("User name","bee"); typ("Password","honey1"); back(); tap("Connect",wait=6); tap("Music",wait=3); tap("Use this folder",wait=8); say("network")
tap("From The Server",wait=9); say("server playing"); shot("net-playing")
print("## kept",sh("shell","run-as",P,"ls").decode()); 
host("sudo systemctl stop smbd; sudo pkill -9 smbd; sleep 1; pgrep smbd"); time.sleep(12); say("12 s without server"); print("## media", sh("shell","dumpsys media_session | grep -A14 beeplayer | grep state=").decode())
time.sleep(25); say("after the song ended"); shot("cut-next"); print("## media", sh("shell","dumpsys media_session | grep -A14 beeplayer | grep -E 'state=|description'").decode())
time.sleep(6); print("## media", sh("shell","dumpsys media_session | grep -A14 beeplayer | grep -E 'state=|description'").decode())
time.sleep(28); say("later"); print("## media", sh("shell","dumpsys media_session | grep -A14 beeplayer | grep -E 'state=|description'").decode())
