package com.mehedee.myra.tv.data

/** A source that Myra can add without the phone setup. */
internal data class PresetSource(val name: String, val url: String)

/**
 * The film and series folders of SamOnline's DhakaFlix servers. The addresses are private to that
 * network. Games, software, tutorials, wrestling and award shows are left out.
 */
internal object SamOnline {
  private const val FLIX_7 = "http://172.16.50.7/DHAKA-FLIX-7"
  private const val FLIX_10 = "http://172.16.50.10/DHAKA-FLIX-10"
  private const val FLIX_12 = "http://172.16.50.12/DHAKA-FLIX-12"
  private const val FLIX_14 = "http://172.16.50.14/DHAKA-FLIX-14"

  /** The names decide the Home library of each source (`SourceLibraries`). */
  val sources = listOf(
    PresetSource("English Movies 1080p", "$FLIX_14/English%20Movies%20%281080p%29/"),
    PresetSource("English Movies", "$FLIX_7/English%20Movies/"),
    PresetSource("TV Series", "$FLIX_12/TV-WEB-Series/"),
    PresetSource("IMDb Top 250", "$FLIX_14/IMDb%20Top-250%20Movies/"),
    PresetSource("Hindi Movies", "$FLIX_14/Hindi%20Movies/"),
    PresetSource("South Indian Movies", "$FLIX_14/SOUTH%20INDIAN%20MOVIES/"),
    PresetSource("Kolkata Bangla Movies", "$FLIX_7/Kolkata%20Bangla%20Movies/"),
    PresetSource("Korean TV", "$FLIX_14/KOREAN%20TV%20%26%20WEB%20Series/"),
    PresetSource("Animation Movies 1080p", "$FLIX_14/Animation%20Movies%20%281080p%29/"),
    PresetSource("Animation Movies", "$FLIX_14/Animation%20Movies/"),
    PresetSource("Anime & Cartoons", "$FLIX_10/Anime%20%26%20Cartoon%20TV%20Series/"),
    PresetSource("Foreign Language Movies", "$FLIX_7/Foreign%20Language%20Movies/"),
    PresetSource("Documentaries", "$FLIX_10/Documentary/"),
    PresetSource("3D Movies", "$FLIX_7/3D%20Movies/"),
  )
}
