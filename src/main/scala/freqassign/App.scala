package freqassign

import java.util.concurrent.CountDownLatch

/**
 * 命令行演示：加载 data/fictional-network.json，跑四个典型场景并打印校核报告。
 *
 * 运行：
 *   scalac 编译后  java -cp out:data freqassign.DemoApp
 *   或             sbt run
 */
object DemoApp {

  def main(args: Array[String]): Unit = {
    val net = DataLoader.loadDefault()
    println("=" * 78)
    println(" 频率指配校核服务 · 虚构数据演示（澜江省，所有频段/台站/协调均为虚构）")
    println("=" * 78)
    println(s" 加载频段 ${net.bands.size} 个：${net.bands.map(_.id).mkString(", ")}")
    println(s" 台站 ${net.sites.size} 个，既有指配 ${net.assignments.size} 条，边境线 ${net.borders.size} 条")
    println()

    scenarioIntermodCheck(net)
    scenarioBorderSearch(net)
    scenarioDistanceCheck(net)
    scenarioCenterSearch(net)

    println("=" * 78)
    println(" 演示结束。启动 HTTP 服务：java -cp <classes>:data freqassign.ServerApp [port]")
    println(" API：GET /api/health · GET /api/network · POST /api/check · POST /api/assign · GET /")
    println("=" * 78)
  }

  /** 场景一：同址新对讲机申请 156.400 MHz —— 与既有频率组合产生 IM3 落到值守接收频率。 */
  def scenarioIntermodCheck(net: Network): Unit = {
    val site = net.siteById("S-LZ-01")
    val req = AssignmentRequest(
      applicant = "岚洲安保总队",
      deviceKind = "walkie-talkie",
      site = site,
      bandIds = Vector("SX-156-SIMPLEX"),
      channelWidthHz = 12500L,
      rf = RfParams(powerW = 25.0, antennaHeightM = 40.0, antennaGainDbi = 2.0),
      preferredTxHz = Some(156_400_000L)
    )
    val report = Engine.run(net, req)
    printReport("场景一 · 同址互调校核（拟用 156.400000 MHz，S-LZ-01 岚洲市中心站）", report)
  }

  /** 场景二：边境望关站搜索 UHF 双工 + 156 单工段，须避开北原国协调频率。 */
  def scenarioBorderSearch(net: Network): Unit = {
    val site = net.siteById("S-WG-01")
    val req = AssignmentRequest(
      applicant = "望关镇应急通信分队",
      deviceKind = "base-station",
      site = site,
      bandIds = Vector("UHF-410-DUP", "SX-156-SIMPLEX"),
      channelWidthHz = 12500L,
      rf = RfParams(powerW = 50.0, antennaHeightM = 50.0, antennaGainDbi = 4.0)
    )
    val report = Engine.run(net, req)
    printReport("场景二 · 边境站指配搜索（S-WG-01 望关边境站，缓冲区内避让北原国协调频）", report, topN = 5)
  }

  /** 场景三：岚洲西站拟用 411.000 MHz —— 与市中心 UHF 甲台同频，保护距离不足。 */
  def scenarioDistanceCheck(net: Network): Unit = {
    val site = net.siteById("S-LZ-02")
    val req = AssignmentRequest(
      applicant = "岚洲西物流园区基站",
      deviceKind = "base-station",
      site = site,
      bandIds = Vector("UHF-410-DUP"),
      channelWidthHz = 12500L,
      rf = RfParams(powerW = 50.0, antennaHeightM = 30.0, antennaGainDbi = 3.0),
      preferredTxHz = Some(411_000_000L)
    )
    val report = Engine.run(net, req)
    printReport("场景三 · 跨站同频/保护距离校核（拟用 411.000000 MHz，S-LZ-02 岚洲西站）", report)
  }

  /** 场景四：市中心单工段为新对讲机搜索最优信道。 */
  def scenarioCenterSearch(net: Network): Unit = {
    val site = net.siteById("S-LZ-01")
    val req = AssignmentRequest(
      applicant = "岚洲安保总队（新增对讲机）",
      deviceKind = "walkie-talkie",
      site = site,
      bandIds = Vector("SX-156-SIMPLEX"),
      channelWidthHz = 12500L,
      rf = RfParams(powerW = 25.0, antennaHeightM = 40.0, antennaGainDbi = 2.0)
    )
    val report = Engine.run(net, req)
    printReport("场景四 · 市中心 156MHz 单工段信道搜索（S-LZ-01）", report, topN = 6)
  }

  // ---------- 文本报告 ----------

  private def severityMark(s: Severity): String = s match {
    case SeverityError => "  [阻断 ERROR] "
    case SeverityWarning => "  [警告 WARN ] "
    case SeverityInfo => "  [提示 INFO ] "
  }

  def printReport(title: String, report: AssignmentReport, topN: Int = 3): Unit = {
    println("-" * 78)
    println(s"◆ $title")
    val req = report.request
    println(s"  申请人：${req.applicant}（${req.deviceKind}）；站址：${req.site.id} ${req.site.name}")
    println(s"  坐标：(${req.site.location.lat}, ${req.site.location.lon})；" +
      s"射频：${req.rf.powerW.toInt}W / 挂高 ${req.rf.antennaHeightM.toInt}m / 增益 ${req.rf.antennaGainDbi}dBi；" +
      s"带宽 ${req.channelWidthHz / 1000}kHz")

    if (report.environmentFindings.nonEmpty) {
      println(s"  ─ 站址簇内既有互调审计（${report.environmentFindings.size} 条，不阻断新申请）：")
      report.environmentFindings.take(4).foreach { v =>
        println(severityMark(v.severity) + v.message)
      }
    }

    report.bands.foreach { br =>
      println(s"  ─ 频段 ${br.band.id}（${br.band.name}）：" +
        s"共 ${br.candidates.size} 信道，可行 ${br.feasibleCandidates.size} 个")
      val isCheck = req.preferredTxHz.isDefined
      if (isCheck) {
        br.candidates.foreach { c => printCandidateDetail(c) }
      } else {
        br.feasibleCandidates.take(topN).zipWithIndex.foreach { case (c, i) =>
          println(s"    推荐 #${i + 1} 信道序号 ${c.channelIndex}：发射 ${Freq.fmt(c.txHz)} ↔ 接收 ${Freq.fmt(c.rxHz)}" +
            s"（评分 ${"%.1f".format(c.score)}）")
        }
        val blockedExamples = br.candidates.filter(!_.feasible).take(2)
        blockedExamples.foreach { c =>
          val first = c.blockingErrors.headOption
          println(s"    淘汰示例 信道#${c.channelIndex} ${Freq.fmt(c.txHz)}：" +
            first.map(v => s"${v.rule} — ${v.message.take(70)}…").getOrElse("存在阻断"))
        }
      }
    }
    report.bestOverall.foreach { c =>
      println(s"  ★ 综合最优推荐：${c.bandId} 信道 #${c.channelIndex}，" +
        s"发射 ${Freq.fmt(c.txHz)} / 接收 ${Freq.fmt(c.rxHz)}，评分 ${"%.1f".format(c.score)}")
    }
    if (report.bestOverall.isEmpty) println("  ✗ 结论：没有可行频率，需调整频段/站址/功率或与相关台站协调后重新申请。")
    else if (req.preferredTxHz.isDefined) {
      val allOk = report.bands.flatMap(_.candidates).forall(_.feasible)
      println(if (allOk) "  ✓ 结论：该拟用频率通过全部硬性规则校核。"
      else "  ✗ 结论：该拟用频率未通过校核，详见上方阻断项；可改用搜索模式获取推荐信道。")
    }
    println()
  }

  private def printCandidateDetail(c: Candidate): Unit = {
    println(s"  ▶ 候选 信道#${c.channelIndex}：发射 ${Freq.fmt(c.txHz)} / 接收 ${Freq.fmt(c.rxHz)}" +
      s"，评分 ${"%.1f".format(c.score)}，结论：${if (c.feasible) "通过" else "不通过"}")
    if (c.violations.isEmpty) println("    （无任何校核发现）")
    c.violations.foreach { v =>
      val tag = if (!v.candidateRelated && v.severity == SeverityWarning) "〔既有环境〕" else ""
      println(severityMark(v.severity) + tag + v.message)
    }
  }
}

/** HTTP 服务入口：`freqassign.ServerApp [port]`，默认 8080（也可用 PORT 环境变量）。 */
object ServerApp {
  def main(args: Array[String]): Unit = {
    val port = args.headOption.flatMap(_.toIntOption)
      .orElse(Option(System.getenv("PORT")).flatMap(_.toIntOption))
      .getOrElse(8080)
    val net = DataLoader.loadDefault()
    val server = Api.start(net, port)
    println("=" * 70)
    println(s" 频率指配校核服务已启动：http://localhost:$port/")
    println(s" 数据：${net.bands.size} 频段 / ${net.sites.size} 站址 / ${net.assignments.size} 指配 / ${net.borders.size} 边境线（虚构）")
    println(" 接口：GET /api/health | GET /api/network | POST /api/check | POST /api/assign")
    println(" 按 Ctrl+C 停止。")
    println("=" * 70)
    val latch = new CountDownLatch(1)
    Runtime.getRuntime.addShutdownHook(new Thread(() => {
      server.stop(0)
      latch.countDown()
    }))
    latch.await()
  }
}
