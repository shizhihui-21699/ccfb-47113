package freqassign

/**
 * 频率指配校核服务 —— 领域模型。
 *
 * 所有频率内部一律用 Long 表示 Hz，避免 12.5kHz 信道栅格上的浮点误差；
 * 对外展示时再换算 MHz。
 */

/** 频率值（Hz）。 */
final case class Freq(hz: Long) extends AnyVal {
  def MHz: Double = hz / 1_000_000d
  def kHz: Double = hz / 1_000d
  def +(other: Freq): Freq = Freq(hz + other.hz)
  def -(other: Freq): Freq = Freq(hz - other.hz)
  def abs: Freq = Freq(Math.abs(hz))
  def times(n: Int): Freq = Freq(hz * n.toLong)
  override def toString: String = f"${hz / 1_000_000d}%.6f MHz"
}

object Freq {
  def mhz(v: Double): Freq = Freq(Math.round(v * 1_000_000d))
  def khz(v: Double): Freq = Freq(Math.round(v * 1_000d))

  /** 把任意 Hz 吸附到 spacingHz 栅格上（以 0 Hz 为原点）。 */
  def snap(hz: Long, spacingHz: Long): Long =
    Math.round(hz.toDouble / spacingHz.toDouble).toLong * spacingHz

  /** 格式化为 "156.400000 MHz"。 */
  def fmt(hz: Long): String = f"${hz / 1_000_000d}%.6f MHz"
}

/** 经纬度（WGS84 近似；本服务数据均为虚构）。 */
final case class LatLon(lat: Double, lon: Double)

/** 地理距离工具：大圆距离 + 点到折线距离。 */
object Geo {
  private val EarthRadiusKm = 6371.0088

  private def rad(d: Double): Double = d * Math.PI / 180d

  /** 两点大圆距离（km，Haversine）。 */
  def haversineKm(a: LatLon, b: LatLon): Double = {
    val dLat = rad(b.lat - a.lat)
    val dLon = rad(b.lon - a.lon)
    val la1 = rad(a.lat)
    val la2 = rad(b.lat)
    val h = Math.sin(dLat / 2d) * Math.sin(dLat / 2d) +
      Math.cos(la1) * Math.cos(la2) * Math.sin(dLon / 2d) * Math.sin(dLon / 2d)
    2d * EarthRadiusKm * Math.asin(Math.sqrt(h))
  }

  /**
   * 点 p 到线段 a-b 的近似距离（km）。
   * 局部等距圆柱投影，经度方向按 p 纬度修正；尺度对省级范围足够。
   */
  def distanceToSegmentKm(p: LatLon, a: LatLon, b: LatLon): Double = {
    val kx = 111.320 * Math.cos(rad(p.lat)) // 每经度度对应的 km
    val ky = 110.574                        // 每纬度度对应的 km
    val px = (p.lon - a.lon) * kx
    val py = (p.lat - a.lat) * ky
    val dx = (b.lon - a.lon) * kx
    val dy = (b.lat - a.lat) * ky
    val len2 = dx * dx + dy * dy
    if (len2 < 1e-12) {
      Math.hypot(px, py)
    } else {
      val t = math.max(0d, math.min(1d, (px * dx + py * dy) / len2))
      val cx = t * dx
      val cy = t * dy
      Math.hypot(px - cx, py - cy)
    }
  }

  /** 点到折线的最短距离（km）。 */
  def distanceToPolylineKm(p: LatLon, line: Seq[LatLon]): Double = {
    if (line.isEmpty) Double.PositiveInfinity
    else line.sliding(2).map { case Seq(a, b) => distanceToSegmentKm(p, a, b) }.min
  }
}

/** 信道频段/双工计划。 */
final case class Band(
    id: String,
    name: String,
    service: String,
    txStartHz: Long,
    txEndHz: Long,
    rxStartHz: Long,
    rxEndHz: Long,
    spacingHz: Long,
    duplexShiftHz: Long,
    duplexToleranceHz: Long,
    maxChannelWidthHz: Long,
    note: String = ""
) {
  /** 发射信道中心频率（栅格对齐，闭区间）。 */
  lazy val txChannels: Vector[Long] = Band.channels(txStartHz, txEndHz, spacingHz)

  /** 接收信道中心频率。 */
  lazy val rxChannels: Vector[Long] = Band.channels(rxStartHz, rxEndHz, spacingHz)

  /** 给定发射频率的规范配对接收频率。 */
  def pairedRx(txHz: Long): Long = txHz + duplexShiftHz

  /** 发射频率是否落在本频段发射信道栅格上；返回信道序号（从 0 起）。 */
  def txChannelIndexOf(hz: Long): Option[Int] = {
    val i = Math.round((hz - txStartHz).toDouble / spacingHz).toInt
    if (i >= 0 && i < txChannels.size && txChannels(i) == hz) Some(i) else None
  }

  def rxChannelIndexOf(hz: Long): Option[Int] = {
    val i = Math.round((hz - rxStartHz).toDouble / spacingHz).toInt
    if (i >= 0 && i < rxChannels.size && rxChannels(i) == hz) Some(i) else None
  }
}

object Band {
  def channels(startHz: Long, endHz: Long, spacingHz: Long): Vector[Long] =
    Iterator.iterate(startHz)(_ + spacingHz).takeWhile(_ <= endHz).toVector
}

/** 台站（物理站址）。 */
final case class Site(
    id: String,
    name: String,
    location: LatLon,
    terrain: String = "unknown"
)

/** 发射机射频参数：功率 W、天线挂高 m、天线增益 dBi。 */
final case class RfParams(powerW: Double, antennaHeightM: Double, antennaGainDbi: Double = 2.0) {
  /** 等效全向辐射功率 EIRP（W）。 */
  def erpW: Double = powerW * Math.pow(10d, antennaGainDbi / 10d)
}

/** 已核发的频率指配（既有发射/接收对）。 */
final case class ExistingAssignment(
    licenseId: String,
    siteId: String,
    stationName: String,
    bandId: String,
    txHz: Long,
    rxHz: Long,
    channelWidthHz: Long,
    rf: RfParams,
    note: String = ""
)

/** 边境协调频率（已与邻国协调、边境缓冲区内必须避开）。 */
final case class CoordinatedChannel(
    bandId: String,
    txHz: Long,
    rxHz: Long,
    neighbor: String,
    reference: String
)

/** 边境线（折线 + 缓冲区 + 协调频率清单）。 */
final case class BorderLine(
    id: String,
    name: String,
    neighborCountry: String,
    bufferKm: Double,
    points: Vector[LatLon],
    coordinated: Vector[CoordinatedChannel]
)

/** 校核规则参数（虚构标定值，可在数据文件中调整）。 */
final case class RuleConfig(
    imRadiusKm: Double = 3.0,
    imToleranceHz: Long = 6250L,
    borderBufferKm: Double = 15.0,
    /** 同址/共站判定半径：该距离内频率精确重合视为直接占用冲突；更远的同频由保护距离规则裁决复用。 */
    coLocatedKm: Double = 0.5,
    sameChannelBaseKm: Double = 28.0,
    adjacentBaseKm: Double = 14.0,
    nextAdjacentBaseKm: Double = 6.0,
    powerCoeff: Double = 5.0,
    refErpW: Double = 25.0,
    heightCoeffInterferer: Double = 1.1,
    heightCoeffVictim: Double = 0.5,
    refHeightM: Double = 30.0,
    borderMatchToleranceHz: Long = 6250L
)

/** 全量网络数据。 */
final case class Network(
    meta: Map[String, String],
    config: RuleConfig,
    bands: Vector[Band],
    sites: Vector[Site],
    assignments: Vector[ExistingAssignment],
    borders: Vector[BorderLine]
) {
  val bandById: Map[String, Band] = bands.map(b => b.id -> b).toMap
  val siteById: Map[String, Site] = sites.map(s => s.id -> s).toMap

  def siteOf(a: ExistingAssignment): Site =
    siteById.getOrElse(a.siteId, Site(a.siteId, a.siteId, LatLon(0, 0)))
}

/** 严重级别。 */
sealed trait Severity { def label: String }
case object SeverityError extends Severity { val label = "ERROR" }
case object SeverityWarning extends Severity { val label = "WARNING" }
case object SeverityInfo extends Severity { val label = "INFO" }

/**
 * 一条校核发现。
 * @param rule      规则码：band-grid / duplex-spacing / channel-occupancy /
 *                  protection-distance / intermodulation / border-coordination / border-zone
 * @param candidateRelated 是否由本次新申请候选频率直接引入（false 表示既有环境本身的问题）
 */
final case class Violation(
    rule: String,
    severity: Severity,
    message: String,
    candidateRelated: Boolean = true,
    detail: Map[String, String] = Map.empty
)

/** 单个候选频率的校核结果。 */
final case class Candidate(
    bandId: String,
    txHz: Long,
    rxHz: Long,
    channelIndex: Int,
    violations: Vector[Violation],
    score: Double
) {
  def feasible: Boolean = !violations.exists(_.severity == SeverityError)
  def blockingErrors: Vector[Violation] = violations.filter(_.severity == SeverityError)
  def candidateWarnings: Vector[Violation] =
    violations.filter(v => v.candidateRelated && v.severity == SeverityWarning)
}

/** 指配申请。 */
final case class AssignmentRequest(
    applicant: String,
    deviceKind: String,
    site: Site,
    bandIds: Vector[String],
    channelWidthHz: Long = 12500L,
    rf: RfParams = RfParams(25.0, 30.0),
    preferredTxHz: Option[Long] = None,
    /** 校核模式下申请人拟用的接收频率；缺省按频段双工计划由发射频率配对。 */
    preferredRxHz: Option[Long] = None
)

/** 一个频段的搜索结果。 */
final case class BandResult(band: Band, candidates: Vector[Candidate]) {
  def feasibleCandidates: Vector[Candidate] = candidates.filter(_.feasible)
  def best: Option[Candidate] = feasibleCandidates.headOption
}

/** 一次指配/校核的完整报告。 */
final case class AssignmentReport(
    request: AssignmentRequest,
    bands: Vector[BandResult],
    environmentFindings: Vector[Violation]
) {
  def allCandidates: Vector[Candidate] = bands.flatMap(_.candidates)
  def bestOverall: Option[Candidate] =
    bands.flatMap(_.best).sortBy(-_.score).headOption
}
