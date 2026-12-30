time.sleep(45); say("home"); shot("moods-home")
print("## heard", sh("shell","logcat -d -v brief -s bee:I").decode().replace("\n"," // "))
tap("Library"); tap("sad",wait=6); ns=[n for n in ui().iter("node") if n.get("text")=="sad"]; a=list(map(int,re.findall(r"\d+",ns[-1].get("bounds")))); sh("shell","input","tap",str(a[0]+20),str(a[1]+10)); time.sleep(3); say("player"); shot("moods-player"); tap("Queue",wait=2); say("flow after sad"); shot("moods-queue"); back(); back()
tap("Home",wait=2); tap("Melancholy",wait=5); say("melancholy")
