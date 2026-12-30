tap("Library",wait=2); tap("Honey Light",wait=2)
ns=[n for n in ui().iter("node") if n.get("text")=="Honey Light"]
a=list(map(int,re.findall(r"\d+",ns[-1].get("bounds")))); sh("shell","input","tap",str(a[0]+20),str(a[1]+10)); time.sleep(2)
tap("Repeat off",wait=1); tap("Repeat all",wait=1); tap("Lyrics",wait=4); say("lyrics"); shot("lyr1"); time.sleep(12); say("lyrics later"); shot("lyr2")
