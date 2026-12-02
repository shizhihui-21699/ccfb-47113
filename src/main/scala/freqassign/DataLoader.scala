package freqassign

import java.io.{File, InputStream}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}

/** 从 data/fictional-network.json（或 classpath 资源）加载虚构网络数据。 */
object DataLoader {

  /** 默认数据文件的候选位置（相对工作目录、环境变量、classpath）。 */
  def defaultPathCandidates: Seq[String] = {
    val fromEnv = Option(System.getenv("FREQ_DATA_FILE")).toSeq
    fromEnv ++ Seq(
      "data/fictional-network.json",
      "../data/fictional-network.json",
      "/Users/shizhihui/ccfb/runs/47113/workspace/data/fictional-network.json"
    )
  }

  def loadDefault(): Network = {
    val path = defaultPathCandidates.find(p => Files.isRegularFile(Paths.get(p)))
    path match {
      case Some(p) => loadFile(p)
      case None => loadResource("/fictional-network.json")
        .getOrElse(throw new IllegalStateException(
          "找不到 fictional-network.json：请在项目根目录运行，或设置 FREQ_DATA_FILE。"))
    }
  }

  def loadFile(path: String): Network = {
    val text = new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8)
    decode(Json.parse(text))
  }

  def loadResource(resource: String): Option[Network] = {
    val in: InputStream = getClass.getResourceAsStream(resource)
    if (in == null) None
    else try {
      val text = scala.io.Source.fromInputStream(in, StandardCharsets.UTF_8.name()).mkString
      Some(decode(Json.parse(text)))
    } finally in.close()
  }

  // ---------- 解码 ----------

  private def reqObj(v: JsValue, what: String): JsObj = v match {
    case o: JsObj => o
    case _ => throw new IllegalArgumentException(s"$what 应为 JSON 对象")
  }

  private def reqLong(o: JsObj, key: String): Long =
    o.int(key).getOrElse(throw new IllegalArgumentException(s"缺少整数字段 $key"))

  private def reqDouble(o: JsObj, key: String): Double =
    o.dbl(key).getOrElse(throw new IllegalArgumentException(s"缺少数值字段 $key"))

  private def reqString(o: JsObj, key: String): String =
    o.str(key).getOrElse(throw new IllegalArgumentException(s"缺少字符串字段 $key"))

  private def decodeRf(o: JsObj): RfParams = {
    val rf = reqObj(o("rf"), "rf")
    RfParams(
      powerW = reqDouble(rf, "powerW"),
      antennaHeightM = reqDouble(rf, "antennaHeightM"),
      antennaGainDbi = rf.dbl("antennaGainDbi").getOrElse(2.0)
    )
  }

  def decode(js: JsValue): Network = {
    val root = reqObj(js, "根")

    val meta: Map[String, String] = root.obj("meta") match {
      case Some(m) => m.fields.collect { case (k, JsStr(v)) => k -> v }.toMap
      case None => Map.empty
    }

    val cfg = root.obj("ruleConfig") match {
      case Some(c) => RuleConfig(
        imRadiusKm = c.dbl("imRadiusKm").getOrElse(3.0),
        imToleranceHz = c.int("imToleranceHz").getOrElse(6250L),
        borderBufferKm = c.dbl("borderBufferKm").getOrElse(15.0),
        coLocatedKm = c.dbl("coLocatedKm").getOrElse(0.5),
        sameChannelBaseKm = c.dbl("sameChannelBaseKm").getOrElse(28.0),
        adjacentBaseKm = c.dbl("adjacentBaseKm").getOrElse(14.0),
        nextAdjacentBaseKm = c.dbl("nextAdjacentBaseKm").getOrElse(6.0),
        powerCoeff = c.dbl("powerCoeff").getOrElse(5.0),
        refErpW = c.dbl("refErpW").getOrElse(25.0),
        heightCoeffInterferer = c.dbl("heightCoeffInterferer").getOrElse(1.1),
        heightCoeffVictim = c.dbl("heightCoeffVictim").getOrElse(0.5),
        refHeightM = c.dbl("refHeightM").getOrElse(30.0),
        borderMatchToleranceHz = c.int("borderMatchToleranceHz").getOrElse(6250L)
      )
      case None => RuleConfig()
    }

    val bands: Vector[Band] = root.arr("bands").getOrElse(Vector.empty).map { bv =>
      val b = reqObj(bv, "band")
      Band(
        id = reqString(b, "id"),
        name = reqString(b, "name"),
        service = b.str("service").getOrElse(""),
        txStartHz = reqLong(b, "txStartHz"),
        txEndHz = reqLong(b, "txEndHz"),
        rxStartHz = reqLong(b, "rxStartHz"),
        rxEndHz = reqLong(b, "rxEndHz"),
        spacingHz = reqLong(b, "spacingHz"),
        duplexShiftHz = reqLong(b, "duplexShiftHz"),
        duplexToleranceHz = b.int("duplexToleranceHz").getOrElse(1000L),
        maxChannelWidthHz = reqLong(b, "maxChannelWidthHz"),
        note = b.str("note").getOrElse("")
      )
    }

    val sites: Vector[Site] = root.arr("sites").getOrElse(Vector.empty).map { sv =>
      val s = reqObj(sv, "site")
      Site(
        id = reqString(s, "id"),
        name = reqString(s, "name"),
        location = LatLon(reqDouble(s, "lat"), reqDouble(s, "lon")),
        terrain = s.str("terrain").getOrElse("unknown")
      )
    }

    val assignments: Vector[ExistingAssignment] =
      root.arr("existingAssignments").getOrElse(Vector.empty).map { av =>
        val a = reqObj(av, "assignment")
        ExistingAssignment(
          licenseId = reqString(a, "licenseId"),
          siteId = reqString(a, "siteId"),
          stationName = a.str("stationName").getOrElse(a.str("licenseId").getOrElse("")),
          bandId = a.str("bandId").getOrElse(""),
          txHz = reqLong(a, "txHz"),
          rxHz = reqLong(a, "rxHz"),
          channelWidthHz = a.int("channelWidthHz").getOrElse(12500L),
          rf = decodeRf(a),
          note = a.str("note").getOrElse("")
        )
      }

    val borders: Vector[BorderLine] = root.arr("borderLines").getOrElse(Vector.empty).map { bv =>
      val b = reqObj(bv, "borderLine")
      val points = b.arr("points").getOrElse(Vector.empty).map { pv =>
        val p = reqObj(pv, "point")
        LatLon(reqDouble(p, "lat"), reqDouble(p, "lon"))
      }
      val coordinated = b.arr("coordinated").getOrElse(Vector.empty).map { cv =>
        val c = reqObj(cv, "coordinated")
        CoordinatedChannel(
          bandId = reqString(c, "bandId"),
          txHz = reqLong(c, "txHz"),
          rxHz = reqLong(c, "rxHz"),
          neighbor = c.str("neighbor").getOrElse(""),
          reference = c.str("reference").getOrElse("")
        )
      }
      BorderLine(
        id = reqString(b, "id"),
        name = reqString(b, "name"),
        neighborCountry = b.str("neighborCountry").getOrElse(""),
        bufferKm = b.dbl("bufferKm").getOrElse(cfg.borderBufferKm),
        points = points,
        coordinated = coordinated
      )
    }

    Network(meta, cfg, bands, sites, assignments, borders)
  }
}
