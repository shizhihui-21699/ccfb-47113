package freqassign

/**
 * 极简 JSON：只覆盖本服务需要的子集（对象、数组、字符串、整数/小数、布尔、null），
 * 无第三方依赖，便于在只有 JDK + Scala 标准库的环境中编译运行。
 */
sealed trait JsValue {
  def compact: String = Json.write(this, pretty = false)
  def pretty: String = Json.write(this, pretty = true)
}

case object JsNull extends JsValue
final case class JsBool(value: Boolean) extends JsValue
final case class JsStr(value: String) extends JsValue
final case class JsInt(value: Long) extends JsValue
final case class JsDouble(value: Double) extends JsValue
final case class JsArr(values: Vector[JsValue]) extends JsValue
final case class JsObj(fields: Vector[(String, JsValue)]) extends JsValue {
  def get(key: String): Option[JsValue] = fields.find(_._1 == key).map(_._2)
  def apply(key: String): JsValue = get(key).getOrElse(JsNull)
  def str(key: String): Option[String] = get(key).collect { case JsStr(s) => s }
  def int(key: String): Option[Long] = get(key).collect {
    case JsInt(n) => n
    case JsDouble(n) => math.round(n)
  }
  def dbl(key: String): Option[Double] = get(key).collect {
    case JsDouble(n) => n
    case JsInt(n) => n.toDouble
  }
  def bool(key: String): Option[Boolean] = get(key).collect { case JsBool(b) => b }
  def obj(key: String): Option[JsObj] = get(key).collect { case o: JsObj => o }
  def arr(key: String): Option[Vector[JsValue]] = get(key).collect { case JsArr(values) => values }
}

object Json {

  // ---------- 解析 ----------

  def parse(input: String): JsValue = new Parser(input).parseValue()

  private final class Parser(input: String) {
    private val cs: Array[Char] = input.toCharArray
    private var pos: Int = 0

    private def fail(msg: String): Nothing =
      throw new IllegalArgumentException(s"JSON 解析失败（位置 $pos）: $msg")

    private def skipWs(): Unit = {
      while (pos < cs.length && (cs(pos) == ' ' || cs(pos) == '\t' || cs(pos) == '\n' || cs(pos) == '\r'))
        pos += 1
    }

    private def startsLiteral(lit: String): Boolean = {
      if (pos + lit.length > cs.length) false
      else {
        var i = 0
        while (i < lit.length && cs(pos + i) == lit.charAt(i)) i += 1
        i == lit.length
      }
    }

    def parseValue(): JsValue = {
      skipWs()
      if (pos >= cs.length) fail("意外的文件结尾")
      cs(pos) match {
        case '{' => parseObject()
        case '[' => parseArray()
        case '"' => JsStr(parseString())
        case 't' | 'f' => parseBool()
        case 'n' => parseNull()
        case '-' => parseNumber()
        case c if c.isDigit => parseNumber()
        case c => fail(s"意外字符 '$c'")
      }
    }

    private def parseObject(): JsObj = {
      pos += 1 // {
      val buf = Vector.newBuilder[(String, JsValue)]
      skipWs()
      if (pos < cs.length && cs(pos) == '}') { pos += 1; return JsObj(buf.result()) }
      while (true) {
        skipWs()
        if (pos >= cs.length || cs(pos) != '"') fail("对象键应为字符串")
        val key = parseString()
        skipWs()
        if (pos >= cs.length || cs(pos) != ':') fail("对象缺少 ':'")
        pos += 1
        val value = parseValue()
        buf += key -> value
        skipWs()
        if (pos >= cs.length) fail("对象未闭合")
        cs(pos) match {
          case ',' => pos += 1
          case '}' => pos += 1; return JsObj(buf.result())
          case c => fail(s"对象中意外字符 '$c'")
        }
      }
      throw new IllegalStateException("unreachable")
    }

    private def parseArray(): JsArr = {
      pos += 1 // [
      val buf = Vector.newBuilder[JsValue]
      skipWs()
      if (pos < cs.length && cs(pos) == ']') { pos += 1; return JsArr(buf.result()) }
      while (true) {
        buf += parseValue()
        skipWs()
        if (pos >= cs.length) fail("数组未闭合")
        cs(pos) match {
          case ',' => pos += 1
          case ']' => pos += 1; return JsArr(buf.result())
          case c => fail(s"数组中意外字符 '$c'")
        }
      }
      throw new IllegalStateException("unreachable")
    }

    private def parseString(): String = {
      // 调用时 cs(pos) == '"'
      pos += 1
      val sb = new StringBuilder
      while (pos < cs.length && cs(pos) != '"') {
        val c = cs(pos)
        if (c == '\\') {
          pos += 1
          if (pos >= cs.length) fail("转义未闭合")
          cs(pos) match {
            case '"'  => sb += '"'; pos += 1
            case '\\' => sb += '\\'; pos += 1
            case '/'  => sb += '/'; pos += 1
            case 'b'  => sb += '\b'; pos += 1
            case 'f'  => sb += '\f'; pos += 1
            case 'n'  => sb += '\n'; pos += 1
            case 'r'  => sb += '\r'; pos += 1
            case 't'  => sb += '\t'; pos += 1
            case 'u' =>
              if (pos + 4 >= cs.length) fail("unicode 转义不完整")
              val hex = new String(cs, pos + 1, 4)
              sb += Integer.parseInt(hex, 16).toChar
              pos += 5
            case e => fail(s"非法转义 \\$e")
          }
        } else {
          sb += c
          pos += 1
        }
      }
      if (pos >= cs.length) fail("字符串未闭合")
      pos += 1 // 结束引号
      sb.toString
    }

    private def parseBool(): JsBool = {
      if (startsLiteral("true")) { pos += 4; JsBool(true) }
      else if (startsLiteral("false")) { pos += 5; JsBool(false) }
      else fail("非法布尔值")
    }

    private def parseNull(): JsNull.type = {
      if (startsLiteral("null")) { pos += 4; JsNull }
      else fail("非法 null")
    }

    private def parseNumber(): JsValue = {
      val start = pos
      if (cs(pos) == '-') pos += 1
      while (pos < cs.length && cs(pos).isDigit) pos += 1
      var isDouble = false
      if (pos < cs.length && cs(pos) == '.') {
        isDouble = true
        pos += 1
        while (pos < cs.length && cs(pos).isDigit) pos += 1
      }
      if (pos < cs.length && (cs(pos) == 'e' || cs(pos) == 'E')) {
        isDouble = true
        pos += 1
        if (pos < cs.length && (cs(pos) == '+' || cs(pos) == '-')) pos += 1
        while (pos < cs.length && cs(pos).isDigit) pos += 1
      }
      val raw = new String(cs, start, pos - start)
      if (isDouble) JsDouble(raw.toDouble) else JsInt(raw.toLong)
    }
  }

  // ---------- 序列化 ----------

  def write(value: JsValue, pretty: Boolean): String = {
    val sb = new StringBuilder(256)
    writeValue(sb, value, pretty, 0)
    sb.toString
  }

  private def writeValue(sb: StringBuilder, v: JsValue, pretty: Boolean, indent: Int): Unit = v match {
    case JsNull => sb.append("null")
    case JsBool(b) => sb.append(if (b) "true" else "false")
    case JsInt(n) => sb.append(n.toString)
    case JsDouble(n) => sb.append(if (n.isWhole) f"$n%.1f" else n.toString)
    case JsStr(s) => writeString(sb, s)
    case JsArr(items) =>
      if (items.isEmpty) sb.append("[]")
      else {
        sb.append('[')
        if (pretty) sb.append('\n')
        items.zipWithIndex.foreach { case (item, i) =>
          if (pretty) sb.append("  " * (indent + 1))
          writeValue(sb, item, pretty, indent + 1)
          if (i < items.size - 1) sb.append(',')
          if (pretty) sb.append('\n')
        }
        if (pretty) sb.append("  " * indent)
        sb.append(']')
      }
    case JsObj(fields) =>
      if (fields.isEmpty) sb.append("{}")
      else {
        sb.append('{')
        if (pretty) sb.append('\n')
        fields.zipWithIndex.foreach { case ((k, vv), i) =>
          if (pretty) sb.append("  " * (indent + 1))
          writeString(sb, k)
          sb.append(if (pretty) ": " else ":")
          writeValue(sb, vv, pretty, indent + 1)
          if (i < fields.size - 1) sb.append(',')
          if (pretty) sb.append('\n')
        }
        if (pretty) sb.append("  " * indent)
        sb.append('}')
      }
  }

  private def writeString(sb: StringBuilder, s: String): Unit = {
    sb.append('"')
    var i = 0
    while (i < s.length) {
      val c = s.charAt(i)
      c match {
        case '"'  => sb.append("\\\"")
        case '\\' => sb.append("\\\\")
        case '\b' => sb.append("\\b")
        case '\f' => sb.append("\\f")
        case '\n' => sb.append("\\n")
        case '\r' => sb.append("\\r")
        case '\t' => sb.append("\\t")
        case _ if c < 0x20 => sb.append(f"\\u${c.toInt}%04x")
        case _ => sb.append(c)
      }
      i += 1
    }
    sb.append('"')
  }
}
