time.sleep(25); say("home measured"); shot("home2")
tap("Library"); tap("Quiet Lake",wait=8); say("flow started"); shot("library")
def player():
    ns=[n for n in ui().iter("node") if n.get("text")==(CUR[0])]
    a=list(map(int,re.findall(r"\d+",ns[-1].get("bounds")))); sh("shell","input","tap",str(a[0]+20),str(a[1]+10)); time.sleep(3)
CUR=["Quiet Lake"]; player(); say("now playing"); shot("playing")
tap("Love this song"); tap("Queue",wait=2); say("queue"); shot("queue"); tap("Pick others",wait=2); say("queue picked again"); back()
tap("Next",wait=3); say("after next"); back()
tap("Library"); tap("Honey Light",wait=4); CUR[0]="Honey Light"; player(); tap("Lyrics",wait=35); say("lyrics"); shot("lyrics")
tap("Share lyrics",wait=2); shot("lyrics-pick"); tap("Make card",wait=4); say("card"); shot("card"); tap("Glow",wait=2); shot("card-glow"); tap("Paper",wait=2); tap("Square",wait=2); shot("card-square"); tap("Save",wait=3)
print("## saved",sh("shell","ls -l /sdcard/Pictures/BeePlayer").decode()); tap("More",wait=3); say("chooser"); back(); back(); back(); back()
say("where")
for _ in range(3):
    if find("Settings"): break
    back()
tap("Settings",wait=2); say("settings"); shot("settings")
for p in ["Bee Flow","Look and feel","Server songs","Library","About and updates"]:
    if p=="Library":
        n=[n for n in ui().iter("node") if n.get("text")=="Library"][0]; a=list(map(int,re.findall(r"\d+",n.get("bounds")))); sh("shell","input","tap",str(a[0]+9),str(a[1]+9)); time.sleep(2)
    else: tap(p,wait=2)
    say("page "+p); shot("set-"+p.split()[0].lower()+p.split()[-1].lower())
    if p=="Look and feel": tap("Turning record"); tap("Mint"); shot("look-mint")
    tap("Back",wait=1.5)
tap("Check for an update",tries=1) if find("Check for an update") else None
tap("Home"); player(); shot("vinyl")
