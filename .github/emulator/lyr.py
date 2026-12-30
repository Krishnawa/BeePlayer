tap("Library",wait=2); tap("Honey Light",wait=2)
ns=[n for n in ui().iter("node") if n.get("text")=="Honey Light"]
a=list(map(int,re.findall(r"\d+",ns[-1].get("bounds")))); sh("shell","input","tap",str(a[0]+20),str(a[1]+10)); time.sleep(2)
tap("Repeat off",wait=1); tap("Repeat all",wait=1); tap("Lyrics",wait=4); say("lyrics"); shot("lyr1"); time.sleep(12); say("lyrics later"); shot("lyr2")
back(); back(); time.sleep(1); tap("Library",wait=2)
p=find("Second Song"); sh("shell","input","swipe",str(p[0]),str(p[1]),str(p[0]),str(p[1]),"900"); time.sleep(1.5); say("menu"); shot("menu")
tap("Hide this song",wait=2); say("hidden"); tap("Settings",wait=2); [sh("shell","input","swipe","500","1900","500","500","300") for _ in range(2)]; shot("settings-new"); time.sleep(1); tap("Phone folders",wait=2); say("folders")
tap("Show 1 hidden song",wait=1); tap("Done"); tap("Library",wait=2); say("back again")
p=find("Second Song"); sh("shell","input","swipe",str(p[0]),str(p[1]),str(p[0]),str(p[1]),"900"); time.sleep(1.5); tap("Hide this folder",wait=3); say("folder hidden")
