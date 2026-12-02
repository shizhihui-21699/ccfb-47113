package freqassign

/**
 * 相邻/同频频道保护距离模型。
 *
 * 这是一个透明的简化工程经验模型（参数为虚构标定值，正式系统应由电波传播
 * 实测/Okumura-Hata 等模型标定）：
 *
 *   d_req = d0(gap)
 *         + kp · log10(ERP_干扰 / ERP_ref)
 *         + kh_i · (sqrt(h_干扰) - sqrt(h_ref))
 *         + kh_v · (sqrt(h_受扰) - sqrt(h_ref))
 *
 * 其中 d0 按频率信道间隔分档：同频 28km、邻道(±1 信道) 14km、
 * 次邻道(±2 信道) 6km；功率越大、干扰端/受扰端天线越高，所需保护距离越大。
 */
object Protection {

  /** 信道间隔分档：0=同频，1=相邻信道，2=次相邻信道，99=间隔更大、本规则不约束。 */
  def gapStep(deltaHz: Long, spacingHz: Long): Int = {
    val g = Math.round(Math.abs(deltaHz).toDouble / spacingHz.toDouble).toInt
    if (g <= 2) g else 99
  }

  /** 未分档的信道间隔数（用于打分排序）。 */
  def channelDistanceSteps(deltaHz: Long, spacingHz: Long): Int =
    Math.round(Math.abs(deltaHz).toDouble / spacingHz.toDouble).toInt

  def gapLabel(gap: Int): String = gap match {
    case 0 => "同频（0 信道间隔）"
    case 1 => "相邻信道（±1 信道）"
    case 2 => "次相邻信道（±2 信道）"
    case _ => s"$gap 信道间隔"
  }

  /** 计算所需保护距离（km）。 */
  def requiredDistanceKm(
      cfg: RuleConfig,
      interferer: RfParams,
      victimAntennaHeightM: Double,
      gapSteps: Int
  ): Double = {
    val d0 = gapSteps match {
      case 0 => cfg.sameChannelBaseKm
      case 1 => cfg.adjacentBaseKm
      case 2 => cfg.nextAdjacentBaseKm
      case _ => 0.0
    }
    if (d0 <= 0d) return 0.0
    val erp = math.max(interferer.erpW, 1e-6)
    val powerAdj = cfg.powerCoeff * math.log10(erp / cfg.refErpW)
    val hInt = math.max(interferer.antennaHeightM, 0.1)
    val hVic = math.max(victimAntennaHeightM, 0.1)
    val heightAdjInt = cfg.heightCoeffInterferer * (math.sqrt(hInt) - math.sqrt(cfg.refHeightM))
    val heightAdjVictim = cfg.heightCoeffVictim * (math.sqrt(hVic) - math.sqrt(cfg.refHeightM))
    math.max(0d, d0 + powerAdj + heightAdjInt + heightAdjVictim)
  }
}
