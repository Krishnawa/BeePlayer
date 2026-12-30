time.sleep(12); tap("Library"); tap("Tum Hi Ho",wait=5)
ns=[n for n in ui().iter("node") if n.get("text")=="Tum Hi Ho"]; a=list(map(int,re.findall(r"\d+",ns[-1].get("bounds")))); sh("shell","input","tap",str(a[0]+20),str(a[1]+10)); time.sleep(3)
tap("Sound",wait=2); tap("BeeRich",wait=2); say("sound"); shot("sound")
tap("Bloom",wait=1.5); say("bloom"); tap("Duplicate",wait=1.5); say("duplicated")
def down(n=1):
    for _ in range(n): sh("shell","input","swipe","60","1900","60","900","400"); time.sleep(1)
def seek(t,n=9):
    for _ in range(n):
        if find(t): return True
        down()
    print("!! NOT FOUND scroll",t); return False
seek("Bee Magic"); shot("magic")
n=[n for n in ui().iter("node") if n.get("checkable")=="true"]
if n: a=list(map(int,re.findall(r"\d+",n[0].get("bounds")))); sh("shell","input","tap",str((a[0]+a[2])//2),str((a[1]+a[3])//2)); time.sleep(1)
say("magic on"); shot("magic-on")
seek("Tube amplifier"); tap("Tube amplifier"); down(); shot("tube"); seek("Lo-fi"); tap("Lo-fi",wait=2); down(1); say("lofi"); shot("lofi"); seek("Bounce"); tap("Bounce"); tap("Deep 808"); shot("beats")
seek("Nature and noise"); down(); tap("Rain"); tap("Sea"); tap("Birds"); say("nature"); shot("nature"); back()
tap("Play",wait=12); say("playing all"); shot("sound-playing"); tap("Quality",wait=5); say("quality"); shot("quality"); back()
tap("Sound",wait=2); say("sound again"); tap("Save",wait=1.5); say("saved"); tap("Rename",wait=2); say("rename"); shot("rename")
print("## cpu", sh("shell","top -b -n 1 -m 6").decode())
