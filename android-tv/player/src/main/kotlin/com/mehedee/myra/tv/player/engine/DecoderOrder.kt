package com.mehedee.myra.tv.player.engine

/** Which video decoders Media3 may use. */
internal object DecoderOrder {
  /**
   * Hardware decoders first. Software decoders are dropped when a hardware decoder exists; they
   * stay only when the TV has nothing else for the type. The order within each group is kept.
   */
  fun <T> video(decoders: List<T>, isHardware: (T) -> Boolean, isSoftwareOnly: (T) -> Boolean): List<T> {
    if (decoders.none(isHardware)) return decoders
    val (hardware, others) = decoders.partition(isHardware)
    return hardware + others.filterNot(isSoftwareOnly)
  }
}
