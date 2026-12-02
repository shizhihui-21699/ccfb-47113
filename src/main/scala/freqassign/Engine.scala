package freqassign

/**
 * 频率指配校核引擎。
 *
 * 对一个候选发射频率依次执行：
 *  1. band-grid          频段/信道栅格/信道宽度合法性
 *  2. duplex-spacing     收发双工间隔合规
 *  3. channel-occupancy  与既有指配频率精确重合
 *  4. protection-distance 同频/邻道/次邻道保护距离（功率 + 天线高度模型）
 *  5. intermodulation    同址/相邻站址三阶互调落点校核
 *  6. border-coordination 边境缓冲区与邻国协调频率避让
 *
 * 搜索模式遍历所选频段的全部信道栅格，逐信道校核并按余量打分排序；
 * 校核模式只评估申请中指定的 preferredTxHz。
 */
object Engine {

  /** 候选站址周围 imRadiusKm 内的站址（同址或相邻站址簇）。 */
  def clusterSites(net: Network, site: Site): Vector[Site] =
    net.sites.filter(s => Geo.haversineKm(site.location, s.location) <= net.config.imRadiusKm)

  /** 簇内既有指配（互调发射源/接收频率来源）。 */
  def clusterAssignments(net: Network, site: Site): Vector[ExistingAssignment] = {
    val ids = clusterSites(net, site).map(_.id).toSet + site.id
    net.assignments.filter(a => ids.contains(a.siteId))
  }

  /** 仅审计既有网络在该站址簇内的互调隐患（与本次申请无关，用于报告摘要）。 */
  def auditEnvironment(net: Network, site: Site): Vector[Violation] = {
    val cfg = net.config
    val cas = clusterAssignments(net, site)
    val emitters = cas.map(a => Intermod.Emitter(a.txHz, a.siteId, s"${a.licenseId} ${a.stationName}", candidate = false))
    val victims = cas.map(a => Intermod.Victim(a.rxHz, a.siteId, s"${a.licenseId} ${a.stationName} 接收", candidate = false))
    Intermod.analyze(cfg, emitters, victims).map(h =>
      Violation(
        rule = "intermodulation",
        severity = SeverityWarning,
        message = s"既有网络互调隐患：${h.formula} = ${Freq.fmt(h.productHz)} 落入 ${h.victimLabel}（${Freq.fmt(h.victimHz)}）；" +
          s"发射源：${h.emitter1Label} 与 ${h.emitter2Label}",
        candidateRelated = false,
        detail = Map(
          "productHz" -> h.productHz.toString,
          "victimHz" -> h.victimHz.toString,
          "formula" -> h.formula
        )
      ))
  }

  /** 评估单个候选频率。 */
  def evaluateCandidate(net: Network, req: AssignmentRequest, band: Band, txHz: Long): Candidate = {
    val cfg = net.config
    // 接收频率：校核时可由申请显式指定（用于双工间隔校核），否则按频段计划配对。
    val rxHz = req.preferredRxHz.getOrElse(band.pairedRx(txHz))
    val violations = Vector.newBuilder[Violation]

    // ---- 规则 1：频段与信道栅格 ----
    band.txChannelIndexOf(txHz) match {
      case Some(i) =>
        if (req.channelWidthHz > band.maxChannelWidthHz) {
          violations += Violation(
            "band-grid", SeverityError,
            s"申请信道宽度 ${req.channelWidthHz / 1000}kHz 超过 ${band.id} 允许的最大 ${band.maxChannelWidthHz / 1000}kHz",
            detail = Map("channelWidthHz" -> req.channelWidthHz.toString, "maxWidthHz" -> band.maxChannelWidthHz.toString))
        }
        if (req.channelWidthHz % band.spacingHz != 0L) {
          violations += Violation(
            "band-grid", SeverityError,
            s"信道宽度 ${req.channelWidthHz / 1000}kHz 不是信道间隔 ${band.spacingHz / 1000}kHz 的整数倍",
            detail = Map("channelWidthHz" -> req.channelWidthHz.toString, "spacingHz" -> band.spacingHz.toString))
        }
        if (i < 0) ()
      case None =>
        val snapped = Freq.snap(txHz, band.spacingHz)
        violations += Violation(
          "band-grid", SeverityError,
          s"发射频率 ${Freq.fmt(txHz)} 不在频段 ${band.id}（${band.name}）的 ${band.spacingHz / 1000}kHz 信道栅格上；" +
            s"最近栅格点为 ${Freq.fmt(snapped)}（信道序号 ${band.txChannelIndexOf(snapped).map(_.toString).getOrElse("?")}）",
          detail = Map("txHz" -> txHz.toString, "snappedHz" -> snapped.toString, "spacingHz" -> band.spacingHz.toString))
    }

    if (rxHz < band.rxStartHz || rxHz > band.rxEndHz || band.rxChannelIndexOf(rxHz).isEmpty) {
      violations += Violation(
        "band-grid", SeverityError,
        s"配对接收频率 ${Freq.fmt(rxHz)}（发射 ${Freq.fmt(txHz)} + 双工间隔 ${band.duplexShiftHz / 1_000_000}MHz）" +
          s"超出 ${band.id} 收信段 ${Freq.fmt(band.rxStartHz)}–${Freq.fmt(band.rxEndHz)} 或不在接收栅格上",
        detail = Map("rxHz" -> rxHz.toString, "rxStartHz" -> band.rxStartHz.toString, "rxEndHz" -> band.rxEndHz.toString))
    }

    // ---- 规则 2：收发间隔 ----
    val actualShift = rxHz - txHz
    if (Math.abs(actualShift - band.duplexShiftHz) > band.duplexToleranceHz) {
      violations += Violation(
        "duplex-spacing", SeverityError,
        s"收发间隔 ${actualShift / 1_000_000d}MHz 与 ${band.id} 规定的 ${band.duplexShiftHz / 1_000_000d}MHz 不符" +
          s"（允许偏差 ${band.duplexToleranceHz / 1000}kHz）",
        detail = Map("actualShiftHz" -> actualShift.toString, "requiredShiftHz" -> band.duplexShiftHz.toString))
    }

    // ---- 规则 3 + 4：对所有既有指配的占用与保护距离 ----
    net.assignments.foreach { e =>
      val eSite = net.siteOf(e)
      val dKm = Geo.haversineKm(req.site.location, eSite.location)
      violations ++= occupancyFindings(cfg, txHz, rxHz, e, dKm)
      violations ++= protectionFindings(cfg, req, band, txHz, rxHz, e, dKm)
    }

    // ---- 规则 5：互调（同址/相邻站址簇） ----
    val cas = clusterAssignments(net, req.site)
    val emitters = cas.map(a => Intermod.Emitter(a.txHz, a.siteId, s"${a.licenseId} ${a.stationName} 发射 ${Freq.fmt(a.txHz)}", candidate = false)) ++
      Seq(Intermod.Emitter(txHz, req.site.id, s"新申请「${req.applicant}」候选发射 ${Freq.fmt(txHz)}", candidate = true))
    val victims = cas.map(a => Intermod.Victim(a.rxHz, a.siteId, s"${a.licenseId} ${a.stationName} 接收 ${Freq.fmt(a.rxHz)}", candidate = false)) ++
      Seq(Intermod.Victim(rxHz, req.site.id, s"新申请「${req.applicant}」候选接收 ${Freq.fmt(rxHz)}", candidate = true))
    Intermod.analyze(cfg, emitters, victims).foreach { h =>
      val severity = if (h.involvesCandidate) SeverityError else SeverityWarning
      val relation = if (h.involvesCandidate) "（涉及本次候选频率，必须避开）" else "（既有环境隐患，供监管参考）"
      violations += Violation(
        rule = "intermodulation",
        severity = severity,
        message = s"互调校核：${h.formula} 产生三阶产物 ${Freq.fmt(h.productHz)}，" +
          s"落入 ${h.victimLabel}，容差 ±${cfg.imToleranceHz / 1000}kHz $relation。" +
          s"组合源：${h.emitter1Label} ＋ ${h.emitter2Label}",
        candidateRelated = h.involvesCandidate,
        detail = Map(
          "productHz" -> h.productHz.toString,
          "victimHz" -> h.victimHz.toString,
          "formula" -> h.formula,
          "involvesCandidate" -> h.involvesCandidate.toString
        )
      )
    }

    // ---- 规则 6：边境协调避让 ----
    net.borders.foreach { line =>
      val dToBorder = Geo.distanceToPolylineKm(req.site.location, line.points)
      val buffer = if (line.bufferKm > 0) line.bufferKm else cfg.borderBufferKm
      if (dToBorder <= buffer) {
        violations += Violation(
          rule = "border-zone",
          severity = SeverityInfo,
          message = s"申请站址距${line.name}最近约 ${"%.1f".format(dToBorder)}km，处于 ${buffer.toInt}km 边境协调缓冲区；" +
            s"须避让已与${line.neighborCountry}协调的频率。",
          candidateRelated = true,
          detail = Map("distanceToBorderKm" -> "%.2f".format(dToBorder), "bufferKm" -> buffer.toString)
        )
        line.coordinated.foreach { c =>
          val txHit = Math.abs(txHz - c.txHz) <= cfg.borderMatchToleranceHz
          val rxHit = Math.abs(rxHz - c.rxHz) <= cfg.borderMatchToleranceHz
          if (txHit || rxHit) {
            val which = (if (txHit) s"候选发射 ${Freq.fmt(txHz)}" else "") +
              (if (txHit && rxHit) " 与 " else "") +
              (if (rxHit && !txHit) s"候选接收 ${Freq.fmt(rxHz)}" else if (rxHit && txHit) s"候选接收 ${Freq.fmt(rxHz)}" else "")
            violations += Violation(
              rule = "border-coordination",
              severity = SeverityError,
              message = s"边境协调冲突：$which 命中已协调给${c.neighbor}的频率（${c.reference}；" +
                s"协调发射 ${Freq.fmt(c.txHz)} / 接收 ${Freq.fmt(c.rxHz)}），该频点在缓冲区内禁止指配。",
              candidateRelated = true,
              detail = Map(
                "neighbor" -> c.neighbor,
                "reference" -> c.reference,
                "coordinatedTxHz" -> c.txHz.toString,
                "coordinatedRxHz" -> c.rxHz.toString
              )
            )
          }
        }
      }
    }

    val all = violations.result()
    Candidate(
      bandId = band.id,
      txHz = txHz,
      rxHz = rxHz,
      channelIndex = band.txChannelIndexOf(txHz).getOrElse(-1),
      violations = all,
      score = score(net, req.site, band, txHz, rxHz, all)
    )
  }

  /**
   * 频率精确重合检查。只有同址/共站（距离 ≤ coLocatedKm）的精确重合才判为直接占用冲突；
   * 远距离同频属于频率复用，是否允许由 protection-distance 规则按保护距离裁决。
   */
  private def occupancyFindings(cfg: RuleConfig, txHz: Long, rxHz: Long, e: ExistingAssignment, dKm: Double): Vector[Violation] = {
    if (dKm > cfg.coLocatedKm) return Vector.empty
    val out = Vector.newBuilder[Violation]
    val coLocated = s"（站址间距 ${"%.2f".format(dKm)}km，同址/共站）"
    if (txHz == e.txHz)
      out += Violation("channel-occupancy", SeverityError,
        s"频率占用：候选发射 ${Freq.fmt(txHz)} 与同址既有许可 ${e.licenseId}（${e.stationName}）发射频率完全相同$coLocated。",
        detail = Map("licenseId" -> e.licenseId, "frequencyHz" -> txHz.toString, "role" -> "tx-tx", "distanceKm" -> "%.3f".format(dKm)))
    if (rxHz == e.rxHz)
      out += Violation("channel-occupancy", SeverityError,
        s"频率占用：候选接收 ${Freq.fmt(rxHz)} 与同址既有许可 ${e.licenseId}（${e.stationName}）接收频率完全相同$coLocated。",
        detail = Map("licenseId" -> e.licenseId, "frequencyHz" -> rxHz.toString, "role" -> "rx-rx", "distanceKm" -> "%.3f".format(dKm)))
    if (txHz == e.rxHz)
      out += Violation("channel-occupancy", SeverityError,
        s"频率占用：候选发射 ${Freq.fmt(txHz)} 与同址既有许可 ${e.licenseId}（${e.stationName}）的接收频率完全相同$coLocated。",
        detail = Map("licenseId" -> e.licenseId, "frequencyHz" -> txHz.toString, "role" -> "tx-existingRx", "distanceKm" -> "%.3f".format(dKm)))
    if (rxHz == e.txHz)
      out += Violation("channel-occupancy", SeverityError,
        s"频率占用：候选接收 ${Freq.fmt(rxHz)} 与同址既有许可 ${e.licenseId}（${e.stationName}）的发射频率完全相同$coLocated。",
        detail = Map("licenseId" -> e.licenseId, "frequencyHz" -> rxHz.toString, "role" -> "rx-existingTx", "distanceKm" -> "%.3f".format(dKm)))
    out.result()
  }

  private def protectionFindings(
      cfg: RuleConfig,
      req: AssignmentRequest,
      band: Band,
      txHz: Long,
      rxHz: Long,
      e: ExistingAssignment,
      dKm: Double
  ): Vector[Violation] = {
    val out = Vector.newBuilder[Violation]
    val spacing = band.spacingHz

    // (a) 候选发射 ↔ 既有发射：频率复用/邻道保护。两方向各算一次所需距离，取保守值。
    val gapTT = Protection.gapStep(txHz - e.txHz, spacing)
    if (gapTT <= 2) {
      val dReqCandidateAsInt = Protection.requiredDistanceKm(cfg, req.rf, e.rf.antennaHeightM, gapTT)
      val dReqExistingAsInt = Protection.requiredDistanceKm(cfg, e.rf, req.rf.antennaHeightM, gapTT)
      val dReq = math.max(dReqCandidateAsInt, dReqExistingAsInt)
      if (dKm + 1e-9 < dReq) {
        out += Violation(
          "protection-distance", SeverityError,
          s"保护距离不足（发射-发射）：候选 ${Freq.fmt(txHz)} 与 ${e.licenseId}（${e.stationName}）" +
            s"${Freq.fmt(e.txHz)} 为${Protection.gapLabel(gapTT)}；两站间距 ${"%.2f".format(dKm)}km，" +
            s"按功率/天线高度计算要求 ≥ ${"%.1f".format(dReq)}km。",
          detail = protectionDetail("candidateTx-existingTx", gapTT, dKm, dReq, e.licenseId))
      }
    }

    // (b) 候选发射（干扰源）→ 既有接收（受扰）
    val gapTR = Protection.gapStep(txHz - e.rxHz, spacing)
    if (gapTR <= 2) {
      val dReq = Protection.requiredDistanceKm(cfg, req.rf, e.rf.antennaHeightM, gapTR)
      if (dKm + 1e-9 < dReq) {
        out += Violation(
          "protection-distance", SeverityError,
          s"保护距离不足（候选发射→既有接收）：候选发射 ${Freq.fmt(txHz)} 与 ${e.licenseId}（${e.stationName}）" +
            s"接收 ${Freq.fmt(e.rxHz)} 为${Protection.gapLabel(gapTR)}；站间距 ${"%.2f".format(dKm)}km < 要求 ${"%.1f".format(dReq)}km。",
          detail = protectionDetail("candidateTx-existingRx", gapTR, dKm, dReq, e.licenseId))
      }
    }

    // (c) 既有发射（干扰源）→ 候选接收（受扰）
    val gapRT = Protection.gapStep(e.txHz - rxHz, spacing)
    if (gapRT <= 2) {
      val dReq = Protection.requiredDistanceKm(cfg, e.rf, req.rf.antennaHeightM, gapRT)
      if (dKm + 1e-9 < dReq) {
        out += Violation(
          "protection-distance", SeverityError,
          s"保护距离不足（既有发射→候选接收）：${e.licenseId} 发射 ${Freq.fmt(e.txHz)} 与候选接收 ${Freq.fmt(rxHz)}" +
            s" 为${Protection.gapLabel(gapRT)}；站间距 ${"%.2f".format(dKm)}km < 要求 ${"%.1f".format(dReq)}km。",
          detail = protectionDetail("existingTx-candidateRx", gapRT, dKm, dReq, e.licenseId))
      }
    }
    out.result()
  }

  private def protectionDetail(pair: String, gap: Int, dKm: Double, dReq: Double, licenseId: String): Map[String, String] =
    Map(
      "pair" -> pair,
      "gapSteps" -> gap.toString,
      "distanceKm" -> "%.3f".format(dKm),
      "requiredKm" -> "%.2f".format(dReq),
      "licenseId" -> licenseId
    )

  /**
   * 排序打分（越高越优先）：
   *  - 硬性错误每个扣 1000（不可行候选沉底）；
   *  - 与全网既有频率的最小信道间隔越大越好（每信道 +2）；
   *  - 候选相关警告每个扣 10；
   *  - 边境缓冲区内在合规前提下小幅扣分，优先内陆充裕频率（权重很小）。
   */
  private def score(net: Network, site: Site, band: Band, txHz: Long, rxHz: Long, violations: Vector[Violation]): Double = {
    val errorCount = violations.count(_.severity == SeverityError)
    val candWarn = violations.count(v => v.candidateRelated && v.severity == SeverityWarning)
    val minSteps = net.assignments.map { e =>
      math.min(
        Protection.channelDistanceSteps(txHz - e.txHz, band.spacingHz),
        Protection.channelDistanceSteps(rxHz - e.rxHz, band.spacingHz)
      )
    }.minOption.getOrElse(0)
    // 边境缓冲区内合规候选小幅降权（越靠近界线越多），使排序优先内陆充裕信道。
    val borderPenalty = net.borders.map { line =>
      val d = Geo.distanceToPolylineKm(site.location, line.points)
      val buffer = if (line.bufferKm > 0) line.bufferKm else net.config.borderBufferKm
      if (d <= buffer) 3.0 * (1.0 - d / buffer) else 0.0
    }.sum
    100.0 + minSteps * 2.0 - errorCount * 1000.0 - candWarn * 10.0 - borderPenalty
  }

  /** 搜索（或单点校核）并生成报告。 */
  def run(net: Network, req: AssignmentRequest): AssignmentReport = {
    val bandIds: Vector[String] =
      if (req.bandIds.nonEmpty) req.bandIds.toVector
      else net.bands.map(_.id)

    val bandResults: Vector[BandResult] = bandIds.flatMap { bid =>
      net.bandById.get(bid).map { band =>
        val evaluated: Vector[Candidate] = req.preferredTxHz match {
          case Some(preferred) => Vector(evaluateCandidate(net, req, band, preferred))
          case None => band.txChannels.map(tx => evaluateCandidate(net, req, band, tx))
        }
        // 可行候选按分数降序、频率升序；不可行候选同样排序供诊断
        val ranked = evaluated.sortBy(c => (-c.score, c.txHz))
        BandResult(band, ranked)
      }
    }

    AssignmentReport(
      request = req,
      bands = bandResults,
      environmentFindings = auditEnvironment(net, req.site)
    )
  }
}
