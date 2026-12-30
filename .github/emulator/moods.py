time.sleep(25)
tap("Library",wait=2); tap("Honey Light",wait=4); time.sleep(2)
tap("Settings",wait=2); tap("Look and feel",wait=2); tap("Turning record"); back(); tap("Home",wait=2); say("home at the end"); shot("moods-end")
ns=[n for n in ui().iter("node") if n.get("text")=="Honey Light"]; a=list(map(int,re.findall(r"\d+",ns[-1].get("bounds")))); sh("shell","input","tap",str(a[0]+20),str(a[1]+10)); time.sleep(3); say("record"); shot("vinyl")
