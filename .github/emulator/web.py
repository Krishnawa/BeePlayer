time.sleep(8); say("pop-up"); shot("web1"); sh("shell","appops","set",P,"REQUEST_INSTALL_PACKAGES","allow"); tap("Download",exact=False,wait=25)
say("installer"); shot("web2")
