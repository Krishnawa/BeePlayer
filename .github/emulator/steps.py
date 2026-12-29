tap("Library"); tap("Honey Light",wait=4); say("playing"); shot("library")
tap("Honey Light",wait=3) if False else None
# open the player from the mini player: the lowest match
ns=[n for n in ui().iter("node") if n.get("text")=="Honey Light"]
a=list(map(int,re.findall(r"\d+",ns[-1].get("bounds")))); sh("shell","input","tap",str(a[0]+20),str(a[1]+10)); time.sleep(3)
say("now playing"); shot("playing")
tap("Quality",wait=6); say("quality"); shot("quality"); sh("shell","input","swipe","500","1900","500","500","300"); time.sleep(3); shot("quality2"); back()
tap("Lyrics",wait=5); say("lyrics"); shot("lyrics"); time.sleep(25); say("lyrics later"); shot("lyrics2"); back()
tap("Sound"); shot("sound-pure"); tap("BeeRich"); tap("Bloom"); say("sound"); shot("sound"); sh("shell","input","swipe","1000","560","100","560","300"); time.sleep(1); tap("Bedroom")
sh("shell","input","swipe","300","2000","300","500","300"); sh("shell","input","swipe","300","2000","300","500","300"); time.sleep(1); shot("lofi"); back()
tap("Play",wait=6); say("lofi playing"); shot("lofi-playing"); tap("Sleep timer"); shot("sleep"); tap("Cancel")
tap("Next",wait=5); say("after next"); shot("next"); back()
tap("Network"); tap("Add a network folder"); typ("Server address","10.0.2.2"); typ("User name","bee"); typ("Password","wrong"); back(); tap("Connect",wait=7); say("wrong password"); shot("net-wrong")
sh("shell","input","swipe","500","900","500","1200"); typ("Password",""); [sh("shell","input","keyevent","67") for _ in range(6)]; sh("shell","input","text","honey1"); back(); tap("Connect",wait=6); say("shares"); tap("Music",wait=3); say("share"); shot("net-folder"); tap("Use this folder",wait=8); say("network"); shot("network")
tap("From The Server",wait=5); say("net playing"); shot("net-playing")
tap("Stats",wait=2); say("stats"); shot("stats"); tap("Settings"); shot("settings"); tap("Home",wait=2); say("home end"); shot("home-end")
sh("shell","appops","set",P,"SYSTEM_ALERT_WINDOW","allow"); tap("Settings"); sh("shell","input","swipe","500","1900","500","500","300"); time.sleep(1); shot("settings2"); tap("Floating bar"); tap("Home")
sh("shell","am","start","-a","android.intent.action.VIEW","-d","geo:10.5,76.2"); time.sleep(8); say("over another app"); shot("floating")
print("## front",sh("shell","dumpsys activity activities | grep -m1 topResumed").decode()); print("## overlay",sh("shell","dumpsys window windows | grep -A3 -i 'beeplayer' | head -12").decode())
