tap("Library"); tap("Tum Hi Ho",wait=4)
shot("nocover"); tap("Next",wait=1)
sh("shell","appops","set",P,"SYSTEM_ALERT_WINDOW","allow"); tap("Settings"); sh("shell","input","swipe","500","1900","500","500","300"); time.sleep(1); shot("settings2"); tap("Floating bar"); tap("Home")
sh("shell","am","start","-a","android.intent.action.VIEW","-d","geo:10.5,76.2"); time.sleep(8); say("over another app"); shot("floating")
print("## front",sh("shell","dumpsys activity activities | grep -m1 topResumed").decode()); print("## overlay",sh("shell","dumpsys window windows | grep -A3 -i 'beeplayer' | head -12").decode())

tap("Pause",wait=3); say("bar paused"); tap("Play",wait=2); tap("Next",wait=3); say("bar next"); tap("Close the bar"); say("bar closed")
