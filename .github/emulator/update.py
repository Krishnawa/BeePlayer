sh("uninstall",P); sp.run("curl -sSL -o /tmp/old.apk https://github.com/Krishnawa/BeePlayer/releases/download/v1.0.0/BeePlayer-1.0.0.apk",shell=True)
print("##",sh("install","-g","/tmp/old.apk",t=180)); print("## before",sh("shell","dumpsys package "+P+" | grep versionName"))
sh("shell","am","start","-W","-n",P+"/.MainActivity"); time.sleep(12); say("pop-up"); shot("update1")
sh("shell","appops","set",P,"REQUEST_INSTALL_PACKAGES","allow")
tap("Download",exact=False,wait=5)
for i in range(12):
    if find("Update") : break
    time.sleep(4)
say("installer"); shot("update2"); tap("Update",wait=12); say("after"); shot("update3")
print("## after",sh("shell","dumpsys package "+P+" | grep versionName"))
