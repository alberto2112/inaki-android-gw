package dev.inaki.desktop

/** What to say in the terminal instead of opening the app, or null to open it. No [version], when it was not packaged. */
internal fun answerTo(args: Array<String>, version: String?): String? = when {
    args.any { it == "--help" || it == "-h" } -> HELP
    "--version" in args -> version?.let { "Iñaki $it" } ?: "Iñaki, not installed"
    else -> null
}

/** Its command in Linux: `inaki` alone is the gateway's. */
private val HELP = """
    Usage: inaki-desktop [--help | --version]

    The desktop client of the Inaki gateway. It opens its window, or shows the one
    that is already open.

      -h, --help   Show this help and exit
      --version    Show the version and exit

    The gateway is another program, with its own command: inaki
""".trimIndent()
