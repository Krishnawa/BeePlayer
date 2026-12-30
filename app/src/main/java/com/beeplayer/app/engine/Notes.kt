package com.beeplayer.app.engine

/** Turns GitHub's automatic release notes into plain lines: the changes only, without names and links. */
fun plainNotes(body: String): String = body.lines().map { it.trim() }
    .filter { (it.startsWith("* ") || it.startsWith("- ")) && "made their first contribution" !in it }
    .joinToString("\n") { "•  " + it.drop(2).replace(Regex(" by @\\S+ in https://\\S+$"), "") }
