package freqassign

/**
 * 规则校核自测（无第三方测试框架）：
 *   scalac 编译后  java -cp out:data:scala-library freqassign.Checks
 * 全部断言通过时退出码 0，否则非 0。
 */
object Checks {
  private var failures = 0
  private var passed = 0

  private def check(cond: Boolean, name: String, detail: => String = ""): Unit = {
    if (cond) { passed += 1; println(s"  PASS  $name") }
    else { failures += 1; println(s"  FAIL  $name  $detail") }
  }

  private def request(
      applicant: String,
      kind: String,
      site: Site,
      bands: Vector[String],
      power: Double,
      height: Double,
      gain: Double,
      tx: Option[Long],
      rx: Option[Long]
  ): AssignmentRequest =
    AssignmentRequest(
      applicant = applicant,
      deviceKind = kind,
      site = site,
      bandIds = bands,
      channelWidthHz = 12500L,
      rf = RfParams(powerW = power, antennaHeightM = height, antennaGainDbi = gain),
      preferredTxHz = tx,
      preferredRxHz = rx
    )

  def main(args: Array[String]): Unit = {
    val net = DataLoader.loadDefault()

    println("== 1. 虚构数据加载 ==")
    check(net.bands.size == 3, "加载 3 个频段", s"actual=${net.bands.size}")
    check(net.sites.size == 5, "加载 5 个站址", s"actual=${net.sites.size}")
    check(net.assignments.size == 11, "加载 11 条既有指配", s"actual=${net.assignments.size}")
    check(net.borders.size == 1, "加载 1 条边境线", s"actual=${net.borders.size}")
    check(net.borders.head.coordinated.size == 5, "边境协调频率 5 条",
      s"actual=${net.borders.head.coordinated.size}")
    check(net.config.coLocatedKm == 0.5, "共站判定半径默认 0.5km", s"actual=${net.config.coLocatedKm}")

    println("== 2. 地理计算 ==")
    val lz1 = net.siteById("S-LZ-01").location
    val lz2 = net.siteById("S-LZ-02").location
    val d12 = Geo.haversineKm(lz1, lz2)
    check(d12 > 12.0 && d12 < 14.0, "岚洲市中心—西站间距约 13.3km", s"d=$d12")
    val wg = net.siteById("S-WG-01").location
    val dBorderWg = Geo.distanceToPolylineKm(wg, net.borders.head.points)
    check(dBorderWg > 0 && dBorderWg <= net.borders.head.bufferKm, "望关站位于边境 15km 缓冲区内",
      s"dToBorder=$dBorderWg")
    val dBorderLz = Geo.distanceToPolylineKm(lz1, net.borders.head.points)
    check(dBorderLz > 50.0, "岚洲市中心远离边境线（>50km）", s"d=$dBorderLz")

    println("== 3. 保护距离模型（功率/天线高度驱动） ==")
    val cfg = net.config
    val dGap0 = Protection.requiredDistanceKm(cfg, RfParams(25.0, 30.0, 2.0), 30.0, 0)
    val dGap1 = Protection.requiredDistanceKm(cfg, RfParams(25.0, 30.0, 2.0), 30.0, 1)
    val dGap2 = Protection.requiredDistanceKm(cfg, RfParams(25.0, 30.0, 2.0), 30.0, 2)
    check(dGap0 > dGap1 && dGap1 > dGap2, "保护距离随信道间隔分档递减", f"$dGap0%.1f > $dGap1%.1f > $dGap2%.1f")
    val dHigh = Protection.requiredDistanceKm(cfg, RfParams(100.0, 80.0, 5.0), 60.0, 1)
    check(dHigh > dGap1, "功率更大、天线更高时所需保护距离增大", f"high=$dHigh%.1f base=$dGap1%.1f")
    check(Protection.gapStep(12500L, 12500L) == 1 &&
      Protection.gapStep(25000L, 12500L) == 2 &&
      Protection.gapStep(100000L, 12500L) == 99, "频率差→信道档分档正确")

    println("== 4. 场景一：同址互调（2f1−f2 落到接收频率） ==")
    val r1 = Engine.run(net, request(
      "岚洲安保总队", "walkie-talkie", net.siteById("S-LZ-01"),
      Vector("SX-156-SIMPLEX"), 25.0, 40.0, 2.0, Some(156_400_000L), None))
    val c1 = r1.bands.head.candidates.head
    check(!c1.feasible, "拟用 156.400000 MHz 校核不通过")
    val imErr = c1.violations.filter(v => v.rule == "intermodulation" &&
      v.severity == SeverityError && v.candidateRelated)
    check(imErr.size == 2, "恰好 2 条涉及候选的 IM3 阻断", s"actual=${imErr.size}")
    check(imErr.exists(_.message.contains("156.500000")), "互调产物 2×156.4−156.3=156.5 命中值守接收 C")
    check(imErr.exists(_.message.contains("156.300000")), "互调产物 2×156.4−156.5=156.3 命中对讲 B 接收")
    check(r1.environmentFindings.size >= 2, "环境既有互调审计输出隐患（含 156.3/156.1→156.1 跨频段）",
      s"env=${r1.environmentFindings.size}")

    println("== 5. 场景四：市中心单工段搜索与推荐 ==")
    val r4 = Engine.run(net, request(
      "岚洲安保总队（新增）", "walkie-talkie", net.siteById("S-LZ-01"),
      Vector("SX-156-SIMPLEX"), 25.0, 40.0, 2.0, None, None))
    val sxCenter = r4.bands.head
    check(sxCenter.best.exists(_.txHz == 156_987_500L), "最优推荐为 ch79 = 156.987500 MHz",
      sxCenter.best.map(c => s"ch${c.channelIndex}/${Freq.fmt(c.txHz)}").getOrElse("none"))
    check(sxCenter.candidates.find(_.channelIndex == 79).exists(_.feasible), "ch79 无阻断")
    check(!sxCenter.candidates.find(_.channelIndex == 32).get.feasible, "ch32(156.4) 在搜索中同样被互调阻断")
    check(!sxCenter.candidates.find(_.channelIndex == 0).get.feasible,
      "ch0(156.0) 被跨频段互调阻断：2×156.0−156.5=155.5 落入 VHF 接收")
    check(sxCenter.candidates.find(_.channelIndex == 72).get.violations
      .exists(v => v.rule == "intermodulation" && v.severity == SeverityError),
      "ch72(156.9)：既有 2×156.5−156.1=156.9 落到候选接收，阻断")

    println("== 6. 收发双工间隔规则（显式 rxHz） ==")
    val rDupBad = Engine.run(net, request(
      "双工测试-错", "base-station", net.siteById("S-LZ-01"),
      Vector("UHF-410-DUP"), 50.0, 45.0, 3.0, Some(410_000_000L), Some(420_500_000L)))
    val cDupBad = rDupBad.bands.head.candidates.head
    check(cDupBad.violations.exists(v => v.rule == "duplex-spacing" && v.severity == SeverityError),
      "收/发间隔 10.5MHz ≠ 规定 10MHz 触发 duplex-spacing")
    val rDupOk = Engine.run(net, request(
      "双工测试-对", "base-station", net.siteById("S-YL-01"),
      Vector("UHF-410-DUP"), 100.0, 80.0, 5.0, Some(410_000_000L), Some(420_000_000L)))
    val cDupOk = rDupOk.bands.head.candidates.head
    check(!cDupOk.violations.exists(_.rule == "duplex-spacing"), "正确配对 +10MHz 无 duplex-spacing")
    check(cDupOk.feasible, "云岭山站干净频点 410.0/420.0 可行")

    println("== 7. 场景三：跨站同频与保护距离 ==")
    val r3 = Engine.run(net, request(
      "岚洲西物流园区基站", "base-station", net.siteById("S-LZ-02"),
      Vector("UHF-410-DUP"), 50.0, 30.0, 3.0, Some(411_000_000L), None))
    val c3 = r3.bands.head.candidates.head
    check(!c3.feasible, "西站拟用 411.000 不通过")
    val pd = c3.violations.filter(v => v.rule == "protection-distance" && v.severity == SeverityError)
    check(pd.nonEmpty, "触发 protection-distance 阻断", c3.violations.map(_.rule).mkString(","))
    check(pd.exists(_.detail.getOrElse("requiredKm", "0").toDouble >= 30.0),
      "同频保护距离要求 ≥30km（实测站距 13.26km）",
      pd.headOption.flatMap(_.detail.get("requiredKm")).toString)
    check(c3.violations.forall(_.rule != "channel-occupancy"),
      "相距 13km 的同频不判为同址占用，而由保护距离规则裁决")

    println("== 8. 场景二：边境协调避让与远距离复用 ==")
    val rb = Engine.run(net, request(
      "望关镇应急通信分队", "base-station", net.siteById("S-WG-01"),
      Vector("UHF-410-DUP", "SX-156-SIMPLEX"), 50.0, 50.0, 4.0, None, None))
    val uhfBorder = rb.bands.find(_.band.id == "UHF-410-DUP").get
    val sxBorder = rb.bands.find(_.band.id == "SX-156-SIMPLEX").get
    def ch(br: BandResult, i: Int): Candidate = br.candidates.find(_.channelIndex == i).get

    check(!ch(uhfBorder, 128).feasible &&
      ch(uhfBorder, 128).violations.exists(_.rule == "border-coordination"), "UHF ch128=411.6 命中北原协调 BY-COORD-017")
    check(!ch(uhfBorder, 192).feasible &&
      ch(uhfBorder, 192).violations.exists(_.rule == "border-coordination"), "UHF ch192=412.4 命中北原协调")
    check(!ch(sxBorder, 16).feasible &&
      ch(sxBorder, 16).violations.exists(_.rule == "border-coordination"), "SX ch16=156.200 命中协调 BY-COORD-018")
    check(!ch(sxBorder, 70).feasible &&
      ch(sxBorder, 70).violations.exists(_.rule == "border-coordination"), "SX ch70=156.875 命中协调")
    check(!ch(sxBorder, 20).feasible &&
      ch(sxBorder, 20).violations.exists(_.rule == "border-coordination"),
      "SX ch20=156.250 命中 VHF 协调对的收信腿 156.250（跨频段协调）")
    check(!ch(sxBorder, 4).feasible &&
      ch(sxBorder, 4).violations.exists(v => v.rule == "protection-distance") &&
      ch(sxBorder, 4).violations.exists(v => v.rule == "intermodulation"),
      "边境同站 ch4=156.050 同时触发保护距离与互调")
    check(ch(sxBorder, 24).feasible,
      "边境 SX ch24=156.300 与市中心台同频但相距约 233km，保护距离满足 → 允许复用")
    check(ch(uhfBorder, 80).feasible,
      "边境 UHF ch80=411.000 与市中心 UHF 甲台同频但相距约 233km → 允许复用")
    check(rb.bestOverall.exists(_.txHz == 414_987_500L), "边境搜索综合最优为 UHF ch399=414.9875")
    check(rb.allCandidates.filter(_.feasible).forall(_.blockingErrors.isEmpty), "所有 feasible 候选均无 ERROR 级发现")

    println("== 9. JSON 解析/序列化 ==")
    val parsed = Json.parse("""{"a":[1,2.5,true,null,"x"], "b":{"c":"d\"e"},"n":-7}""")
    val po = parsed.asInstanceOf[JsObj]
    check(po.arr("a").exists(_.size == 5), "JSON 数组解析")
    check(po.arr("a").get(4) == JsStr("x"), "JSON null/字符串元素")
    check(po.obj("b").flatMap(_.str("c")).contains("d\"e"), "JSON 引号转义")
    check(po.int("n").contains(-7L), "JSON 负整数")
    // 运行时拼出字面量 中，避免 Scala 编译器在源码阶段先做 Unicode 转义
    val unicodeJson = """{"s":"x""" + ("\\" + "u4e2d") + """"}"""
    val pu = Json.parse(unicodeJson).asInstanceOf[JsObj]
    check(pu.str("s").exists(_ == "x中"), "JSON \\uXXXX 转义在解析器中生效", pu.str("s").toString)
    val rt = Json.parse(Api.violationJson(Violation("r", SeverityError, "消息\n换行", detail = Map("k" -> "v"))).compact)
    check(rt.asInstanceOf[JsObj].str("message").exists(_.contains("\n")), "JSON 换行转义序列化/反序列化往返")
    val rt2 = Json.parse(Api.violationJson(Violation("r", SeverityError, "含\"引号\"与\\反斜杠", detail = Map.empty)).compact)
    check(rt2.asInstanceOf[JsObj].str("message").exists(s => s.contains("\"") && s.contains("\\")),
      "JSON 引号/反斜杠往返")

    println()
    if (failures == 0) {
      println(s"✅ 全部自测通过：$passed 项断言。")
      sys.exit(0)
    } else {
      println(s"❌ 自测失败：$failures 项失败，$passed 项通过。")
      sys.exit(1)
    }
  }
}
