package freqassign

/**
 * 三阶互调（IM3）分析。
 *
 * 同址或相邻站址（由调用方按 imRadiusKm 圈定簇）的多个发射频率 f1、f2
 * 会产生三阶互调产物：
 *
 *   p1 = 2·f1 − f2
 *   p2 = 2·f2 − f1
 *
 * 若某个产物落入簇内任一接收频率（容差 imToleranceHz，取半个 12.5kHz 信道），
 * 则该接收链路可能受到互调干扰，指配必须避开。
 *
 * 本分析同时覆盖：
 *  - 新候选发射与既有发射组合（involvesCandidate=true，硬性阻断）；
 *  - 既有发射之间已存在的互调（involvesCandidate=false，作为环境隐患提示）。
 */
object Intermod {

  /** 发射源。 */
  final case class Emitter(freqHz: Long, siteId: String, label: String, candidate: Boolean)

  /** 受扰接收频率。 */
  final case class Victim(freqHz: Long, siteId: String, label: String, candidate: Boolean)

  /** 一条互调命中。 */
  final case class ImHit(
      productHz: Long,
      formula: String,
      emitter1Label: String,
      emitter2Label: String,
      victimHz: Long,
      victimLabel: String,
      involvesCandidate: Boolean
  )

  def analyze(cfg: RuleConfig, emitters: Seq[Emitter], victims: Seq[Victim]): Vector[ImHit] = {
    val hits = Vector.newBuilder[ImHit]
    for (i <- emitters.indices; j <- i + 1 until emitters.size) {
      val a = emitters(i)
      val b = emitters(j)
      // 两个方向的 IM3 产物
      val products: Seq[(Long, String, Emitter, Emitter)] = Seq(
        (2L * a.freqHz - b.freqHz,
          s"2×${Freq.fmt(a.freqHz)} − ${Freq.fmt(b.freqHz)}", a, b),
        (2L * b.freqHz - a.freqHz,
          s"2×${Freq.fmt(b.freqHz)} − ${Freq.fmt(a.freqHz)}", b, a)
      )
      products.foreach { case (productHz, formula, ea, eb) =>
        victims.foreach { v =>
          if (math.abs(productHz - v.freqHz) <= cfg.imToleranceHz) {
            hits += ImHit(
              productHz = productHz,
              formula = formula,
              emitter1Label = ea.label,
              emitter2Label = eb.label,
              victimHz = v.freqHz,
              victimLabel = v.label,
              involvesCandidate = ea.candidate || eb.candidate || v.candidate
            )
          }
        }
      }
    }
    // 去重：同一产物频率 + 同一受害接收 + 同一对发射源可能因容差/方向重复
    hits.result().distinctBy(h => (h.productHz, h.victimHz, h.emitter1Label, h.emitter2Label))
  }
}
