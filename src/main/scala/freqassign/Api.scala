package freqassign

import com.sun.net.httpserver.{HttpExchange, HttpServer}

import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

/**
 * HTTP 服务层（JDK 内置 HttpServer，零第三方依赖）：
 *   GET  /api/health   健康检查与数据规模
 *   GET  /api/network  虚构网络数据（频段/台站/指配/边境协调）
 *   POST /api/check    单个候选频率校核（body 含 txHz）
 *   POST /api/assign   按申请搜索全部信道并排序推荐
 *   GET  /             内置演示控制台页面
 */
object Api {

  // ---------- JSON 映射 ----------

  def violationJson(v: Violation): JsValue = JsObj(Vector(
    "rule" -> JsStr(v.rule),
    "severity" -> JsStr(v.severity.label),
    "message" -> JsStr(v.message),
    "candidateRelated" -> JsBool(v.candidateRelated),
    "detail" -> JsObj(v.detail.toVector.sortBy(_._1).map { case (k, val_) => k -> JsStr(val_) })
  ))

  def candidateJson(c: Candidate): JsValue = JsObj(Vector(
    "bandId" -> JsStr(c.bandId),
    "channelIndex" -> JsInt(c.channelIndex.toLong),
    "txHz" -> JsInt(c.txHz),
    "rxHz" -> JsInt(c.rxHz),
    "txMHz" -> JsDouble(c.txHz / 1_000_000d),
    "rxMHz" -> JsDouble(c.rxHz / 1_000_000d),
    "score" -> JsDouble(math.round(c.score * 100d) / 100d),
    "feasible" -> JsBool(c.feasible),
    "blockingCount" -> JsInt(c.blockingErrors.size.toLong),
    "violations" -> JsArr(c.violations.map(violationJson))
  ))

  def bandResultJson(br: BandResult, limit: Int): JsValue = JsObj(Vector(
    "bandId" -> JsStr(br.band.id),
    "bandName" -> JsStr(br.band.name),
    "service" -> JsStr(br.band.service),
    "spacingHz" -> JsInt(br.band.spacingHz),
    "duplexShiftHz" -> JsInt(br.band.duplexShiftHz),
    "txRangeMHz" -> JsStr(f"${br.band.txStartHz / 1e6}%.4f–${br.band.txEndHz / 1e6}%.4f"),
    "rxRangeMHz" -> JsStr(f"${br.band.rxStartHz / 1e6}%.4f–${br.band.rxEndHz / 1e6}%.4f"),
    "totalChannels" -> JsInt(br.candidates.size.toLong),
    "feasibleCount" -> JsInt(br.feasibleCandidates.size.toLong),
    "best" -> br.best.map(candidateJson).getOrElse(JsNull),
    "candidates" -> JsArr(br.candidates.take(limit).map(candidateJson))
  ))

  def requestJson(r: AssignmentRequest): JsValue = JsObj(Vector(
    "applicant" -> JsStr(r.applicant),
    "deviceKind" -> JsStr(r.deviceKind),
    "site" -> JsObj(Vector(
      "id" -> JsStr(r.site.id),
      "name" -> JsStr(r.site.name),
      "lat" -> JsDouble(r.site.location.lat),
      "lon" -> JsDouble(r.site.location.lon),
      "terrain" -> JsStr(r.site.terrain)
    )),
    "bandIds" -> JsArr(r.bandIds.map(JsStr)),
    "channelWidthHz" -> JsInt(r.channelWidthHz),
    "rf" -> JsObj(Vector(
      "powerW" -> JsDouble(r.rf.powerW),
      "antennaHeightM" -> JsDouble(r.rf.antennaHeightM),
      "antennaGainDbi" -> JsDouble(r.rf.antennaGainDbi)
    )),
    "preferredTxHz" -> r.preferredTxHz.map(JsInt).getOrElse(JsNull),
    "preferredRxHz" -> r.preferredRxHz.map(JsInt).getOrElse(JsNull)
  ))

  def reportJson(r: AssignmentReport, limit: Int): JsValue = JsObj(Vector(
    "request" -> requestJson(r.request),
    "feasible" -> JsBool(r.bestOverall.isDefined),
    "bestOverall" -> r.bestOverall.map(candidateJson).getOrElse(JsNull),
    "bands" -> JsArr(r.bands.map(br => bandResultJson(br, limit))),
    "environmentFindings" -> JsArr(r.environmentFindings.map(violationJson))
  ))

  def networkJson(net: Network): JsValue = JsObj(Vector(
    "meta" -> JsObj(net.meta.toVector.map { case (k, v) => k -> JsStr(v) }),
    "ruleConfig" -> JsObj(Vector(
      "imRadiusKm" -> JsDouble(net.config.imRadiusKm),
      "imToleranceHz" -> JsInt(net.config.imToleranceHz),
      "borderBufferKm" -> JsDouble(net.config.borderBufferKm),
      "coLocatedKm" -> JsDouble(net.config.coLocatedKm),
      "sameChannelBaseKm" -> JsDouble(net.config.sameChannelBaseKm),
      "adjacentBaseKm" -> JsDouble(net.config.adjacentBaseKm),
      "nextAdjacentBaseKm" -> JsDouble(net.config.nextAdjacentBaseKm)
    )),
    "bands" -> JsArr(net.bands.map(b => JsObj(Vector(
      "id" -> JsStr(b.id), "name" -> JsStr(b.name), "service" -> JsStr(b.service),
      "txStartHz" -> JsInt(b.txStartHz), "txEndHz" -> JsInt(b.txEndHz),
      "rxStartHz" -> JsInt(b.rxStartHz), "rxEndHz" -> JsInt(b.rxEndHz),
      "spacingHz" -> JsInt(b.spacingHz), "duplexShiftHz" -> JsInt(b.duplexShiftHz),
      "maxChannelWidthHz" -> JsInt(b.maxChannelWidthHz), "note" -> JsStr(b.note)
    )))),
    "sites" -> JsArr(net.sites.map(s => JsObj(Vector(
      "id" -> JsStr(s.id), "name" -> JsStr(s.name),
      "lat" -> JsDouble(s.location.lat), "lon" -> JsDouble(s.location.lon),
      "terrain" -> JsStr(s.terrain)
    )))),
    "existingAssignments" -> JsArr(net.assignments.map(a => JsObj(Vector(
      "licenseId" -> JsStr(a.licenseId), "siteId" -> JsStr(a.siteId),
      "stationName" -> JsStr(a.stationName), "bandId" -> JsStr(a.bandId),
      "txHz" -> JsInt(a.txHz), "rxHz" -> JsInt(a.rxHz),
      "channelWidthHz" -> JsInt(a.channelWidthHz),
      "rf" -> JsObj(Vector(
        "powerW" -> JsDouble(a.rf.powerW),
        "antennaHeightM" -> JsDouble(a.rf.antennaHeightM),
        "antennaGainDbi" -> JsDouble(a.rf.antennaGainDbi)
      )),
      "note" -> JsStr(a.note)
    )))),
    "borderLines" -> JsArr(net.borders.map(l => JsObj(Vector(
      "id" -> JsStr(l.id), "name" -> JsStr(l.name),
      "neighborCountry" -> JsStr(l.neighborCountry), "bufferKm" -> JsDouble(l.bufferKm),
      "points" -> JsArr(l.points.map(p => JsObj(Vector("lat" -> JsDouble(p.lat), "lon" -> JsDouble(p.lon))))),
      "coordinated" -> JsArr(l.coordinated.map(c => JsObj(Vector(
        "bandId" -> JsStr(c.bandId), "txHz" -> JsInt(c.txHz), "rxHz" -> JsInt(c.rxHz),
        "neighbor" -> JsStr(c.neighbor), "reference" -> JsStr(c.reference)
      ))))
    ))))
  ))

  // ---------- 请求解析 ----------

  private def rfFromJson(o: JsObj): RfParams = {
    val rf = o.obj("rf").getOrElse(o)
    RfParams(
      powerW = rf.dbl("powerW").getOrElse(25.0),
      antennaHeightM = rf.dbl("antennaHeightM").getOrElse(30.0),
      antennaGainDbi = rf.dbl("antennaGainDbi").getOrElse(2.0)
    )
  }

  def requestFromJson(js: JsValue, net: Network): AssignmentRequest = {
    val root = js match { case o: JsObj => o; case _ => throw new IllegalArgumentException("请求体应为 JSON 对象") }
    val siteJs = root.obj("site").getOrElse(throw new IllegalArgumentException("缺少 site 对象（需含 id 或 lat/lon）"))
    val siteId = siteJs.str("id").getOrElse("S-REQUEST")
    val site: Site = net.siteById.get(siteId) match {
      case Some(existing) => existing // 引用已登记站址时以数据中的坐标/名称为准
      case None =>
        val lat = siteJs.dbl("lat").getOrElse(throw new IllegalArgumentException("新站址缺少 lat"))
        val lon = siteJs.dbl("lon").getOrElse(throw new IllegalArgumentException("新站址缺少 lon"))
        Site(siteId, siteJs.str("name").getOrElse("申请站址"), LatLon(lat, lon),
          siteJs.str("terrain").getOrElse("unknown"))
    }
    val requestedBands: Vector[String] = root.arr("bandIds")
      .map(_.collect { case JsStr(s) => s }.toVector).getOrElse(Vector.empty)
    val txHz = root.int("txHz")
    val bandIds =
      if (requestedBands.nonEmpty) requestedBands
      else txHz match {
        case Some(t) => net.bands.filter(b => b.txChannelIndexOf(t).isDefined || (t >= b.txStartHz && t <= b.txEndHz)).map(_.id).toVector
        case None => net.bands.map(_.id)
      }
    AssignmentRequest(
      applicant = root.str("applicant").getOrElse("未命名申请人"),
      deviceKind = root.str("deviceKind").getOrElse("base-station"),
      site = site,
      bandIds = bandIds,
      channelWidthHz = root.int("channelWidthHz").getOrElse(12500L),
      rf = rfFromJson(root),
      preferredTxHz = txHz,
      preferredRxHz = root.int("rxHz")
    )
  }

  // ---------- HTTP ----------

  def start(net: Network, port: Int): HttpServer = {
    val server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 0)
    server.createContext("/", (exchange: HttpExchange) => handle(net, exchange))
    server.setExecutor(Executors.newFixedThreadPool(8))
    server.start()
    server
  }

  private def handle(net: Network, ex: HttpExchange): Unit = {
    val path = ex.getRequestURI.getPath
    val method = ex.getRequestMethod
    try {
      (path, method) match {
        case ("/api/health", "GET") =>
          sendJson(ex, 200, JsObj(Vector(
            "status" -> JsStr("ok"),
            "service" -> JsStr("freq-assign-service"),
            "scala" -> JsStr("2.13"),
            "bands" -> JsInt(net.bands.size.toLong),
            "sites" -> JsInt(net.sites.size.toLong),
            "assignments" -> JsInt(net.assignments.size.toLong),
            "borderLines" -> JsInt(net.borders.size.toLong),
            "dataNotice" -> JsStr("频段/台站/协调数据均为虚构")
          )))
        case ("/api/network", "GET") => sendJson(ex, 200, networkJson(net))
        case ("/api/check", "POST") =>
          val req = requestFromJson(Json.parse(readBody(ex)), net)
          if (req.preferredTxHz.isEmpty) throw new IllegalArgumentException("/api/check 需要 txHz 字段")
          val report = Engine.run(net, req)
          sendJson(ex, 200, reportJson(report, limit = 1))
        case ("/api/assign", "POST") =>
          val body = Json.parse(readBody(ex)) match { case o: JsObj => o; case _ => throw new IllegalArgumentException("请求体应为 JSON 对象") }
          val req = requestFromJson(body, net)
          val limit = body.int("limit").map(_.toInt).getOrElse(10).max(1).min(200)
          val report = Engine.run(net, req)
          sendJson(ex, 200, reportJson(report, limit))
        case ("/", "GET") | ("/index.html", "GET") => sendHtml(ex, WebPage.html)
        case _ => sendJson(ex, 404, JsObj(Vector("error" -> JsStr(s"未知路由: $method $path"))))
      }
    } catch {
      case e: IllegalArgumentException =>
        sendJson(ex, 400, JsObj(Vector("error" -> JsStr(e.getMessage))))
      case e: Throwable =>
        e.printStackTrace()
        sendJson(ex, 500, JsObj(Vector("error" -> JsStr(s"服务器内部错误: ${e.getMessage}"))))
    }
  }

  private def readBody(ex: HttpExchange): String = {
    val is = ex.getRequestBody
    val bos = new ByteArrayOutputStream()
    val buf = new Array[Byte](4096)
    var n = is.read(buf)
    while (n > 0) { bos.write(buf, 0, n); n = is.read(buf) }
    new String(bos.toByteArray, StandardCharsets.UTF_8)
  }

  private def sendJson(ex: HttpExchange, status: Int, js: JsValue): Unit = {
    val bytes = js.compact.getBytes(StandardCharsets.UTF_8)
    val headers = ex.getResponseHeaders
    headers.set("Content-Type", "application/json; charset=utf-8")
    headers.set("Access-Control-Allow-Origin", "*")
    ex.sendResponseHeaders(status, bytes.length)
    ex.getResponseBody.write(bytes)
    ex.close()
  }

  private def sendHtml(ex: HttpExchange, html: String): Unit = {
    val bytes = html.getBytes(StandardCharsets.UTF_8)
    ex.getResponseHeaders.set("Content-Type", "text/html; charset=utf-8")
    ex.sendResponseHeaders(200, bytes.length)
    ex.getResponseBody.write(bytes)
    ex.close()
  }
}
