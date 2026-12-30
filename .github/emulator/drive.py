import subprocess as sp, re, time, base64, sys, xml.etree.ElementTree as E
P="com.beeplayer.app"
def sh(*a,t=60):
    try: return sp.run(["adb",*a],capture_output=True,timeout=t).stdout
    except sp.TimeoutExpired: return b""
def ui():
    for _ in range(4):
        sh("shell","uiautomator","dump","/sdcard/u.xml"); x=sh("exec-out","cat","/sdcard/u.xml")
        try: return E.fromstring(x)
        except Exception: time.sleep(1)
    return E.Element("x")
def find(t,exact=True):
    for n in ui().iter("node"):
        for v in (n.get("text",""),n.get("content-desc","")):
            if (v==t) if exact else (t in v):
                a=list(map(int,re.findall(r"\d+",n.get("bounds")))); return (a[0]+a[2])//2,(a[1]+a[3])//2
def tap(t,exact=True,wait=1.5,tries=4):
    for _ in range(tries):
        p=find(t,exact)
        if p: sh("shell","input","tap",*map(str,p)); time.sleep(wait); return True
        time.sleep(1.2)
    print("!! NOT FOUND:",t, "| on screen:",texts()); return False
def texts(): return [v for n in ui().iter("node") for v in (n.get("text"),n.get("content-desc")) if v]
def shot(name):
    open("/tmp/s.png","wb").write(sh("exec-out","screencap","-p"))
    sp.run("convert /tmp/s.png -resize 460x -quality 72 /tmp/s.jpg",shell=True)
    b=base64.b64encode(open("/tmp/s.jpg","rb").read()).decode()
    print("@@SHOT "+name); [print("@@"+b[i:i+4000]) for i in range(0,len(b),4000)]; print("@@END",flush=True)
def say(n): print("##",n,texts(),flush=True)
def back(): sh("shell","input","keyevent","4"); time.sleep(1.2)
def typ(field,text): tap(field,False,.6); sh("shell","input","text",text); time.sleep(.5)
sh("shell","settings","put","global","hide_error_dialogs","1"); sh("shell","mkdir","-p","/sdcard/Music"); time.sleep(15); tap("Wait",tries=1) if find("Wait") else None
for f in ["honey.flac","second.flac","tumhiho.flac","calm.mp3","dolby.eac3"]: sh("push","/tmp/phone/"+f,"/sdcard/Music/"+f)
W="/sdcard/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Audio"
sh("shell","mkdir -p /sdcard/Recordings '"+W+"'"); sh("push","/tmp/phone/tumhiho.flac",W+"/chat.flac"); sh("push","/tmp/phone/second.flac","/sdcard/Recordings/rec.flac"); sh("push","/tmp/phone/calm.mp3","/sdcard/Download/AUD-20261201-WA0004.mp3")
sh("push","/tmp/phone/anim.gif","/sdcard/Download/anim.gif")
sh("shell","content","call","--uri","content://media/","--method","scan_volume","--arg","external_primary"); time.sleep(5)
print(sp.run(["adb","install","-g","app/build/outputs/apk/release/app-release.apk"],capture_output=True))
sh("logcat","-c"); sh("shell","am","start","-W","-n",P+"/.MainActivity"); time.sleep(9)
say("home"); shot("home")
steps=sys.modules[__name__]
exec(open(".github/emulator/"+sys.argv[1]+".py").read())
print("## LOGCAT"); print(sh("shell","logcat -d -v brief AndroidRuntime:E bee:* *:S | tail -80").decode()); print(sh("shell","pidof",P))
print("## media", sh("shell","dumpsys media_session | grep -A12 beeplayer | head -30").decode())
