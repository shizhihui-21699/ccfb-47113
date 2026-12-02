#!/usr/bin/env bash
#
# 频率指配校核服务 —— 一键编译 + 自测 + 演示冒烟。
#
# 优先使用环境中的 scalac；找不到时依次尝试 SCALA_HOME、本机已下载的
# Scala 2.13 工具链；都没有则回退到 sbt（需要能解析 sbt/依赖，本项目零第三方依赖）。
#
# 用法：
#   scripts/verify.sh                 # 编译、跑 46 项断言、跑一遍 CLI 演示
#   SCALAC=/path/to/scalac scripts/verify.sh
#   JAVA_HOME=/path/to/jdk-17 scripts/verify.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
OUT="$ROOT/target/verify-classes"

# ---------- 定位 JDK ----------
if ! command -v java >/dev/null 2>&1 || ! java -version >/dev/null 2>&1; then
  for cand in \
    /opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
    /opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
    /opt/homebrew/opt/openjdk/libexec/openjdk.jdk/Contents/Home \
    /usr/lib/jvm/java-17-openjdk-amd64 ; do
    if [ -x "$cand/bin/java" ]; then export JAVA_HOME="$cand"; break; fi
  done
fi
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  export PATH="$JAVA_HOME/bin:$PATH"
fi
echo "[verify] java: $(java -version 2>&1 | head -1)"

# ---------- 定位 scalac ----------
SCALAC_BIN="${SCALAC:-}"
if [ -z "$SCALAC_BIN" ] && command -v scalac >/dev/null 2>&1; then
  SCALAC_BIN="$(command -v scalac)"
fi
if [ -z "$SCALAC_BIN" ] && [ -n "${SCALA_HOME:-}" ] && [ -x "$SCALA_HOME/bin/scalac" ]; then
  SCALAC_BIN="$SCALA_HOME/bin/scalac"
fi
if [ -z "$SCALAC_BIN" ] && [ -x /tmp/freq-scala/scala-2.13.16/bin/scalac ]; then
  SCALAC_BIN="/tmp/freq-scala/scala-2.13.16/bin/scalac"
fi

if [ -z "$SCALAC_BIN" ]; then
  if command -v sbt >/dev/null 2>&1; then
    echo "[verify] 未找到 scalac，回退到 sbt：Test/runMain freqassign.Checks"
    sbt -batch 'Test/runMain freqassign.Checks'
    echo "[verify] sbt run 演示冒烟"
    sbt -batch run
    echo "[verify] OK（sbt 路径）"
    exit 0
  fi
  echo "[verify] 错误：找不到 scalac 也找不到 sbt。" >&2
  echo "         安装 Scala 2.13（brew install scala）或 sbt（brew install sbt），" >&2
  echo "         或下载 scala-2.13.x.tgz 后设置 SCALA_HOME。" >&2
  exit 1
fi

SCALA_HOME_RESOLVED="$(cd "$(dirname "$SCALAC_BIN")/.." && pwd)"
SCALA_LIB="$SCALA_HOME_RESOLVED/lib/scala-library.jar"
[ -f "$SCALA_LIB" ] || SCALA_LIB="$(find "$SCALA_HOME_RESOLVED/lib" -maxdepth 1 -name 'scala-library-*.jar' | head -1)"
echo "[verify] scalac: $SCALAC_BIN ($("$SCALAC_BIN" -version 2>&1 | head -1))"

# ---------- 编译主代码 + 测试 ----------
rm -rf "$OUT"
mkdir -p "$OUT"
echo "[verify] 编译 src/main/scala 与 src/test/scala ..."
# shellcheck disable=SC2046
"$SCALAC_BIN" -deprecation -feature -unchecked -d "$OUT" \
  $(find "$ROOT/src/main/scala" "$ROOT/src/test/scala" -name '*.scala')

# ---------- 断言套件 ----------
echo "[verify] 运行 freqassign.Checks ..."
java -Dfile.encoding=UTF-8 -cp "$OUT:$ROOT/data:$SCALA_LIB" freqassign.Checks

# ---------- CLI 演示冒烟 ----------
echo "[verify] 运行 freqassign.DemoApp（输出写入 target/demo.log）..."
java -Dfile.encoding=UTF-8 -cp "$OUT:$ROOT/data:$SCALA_LIB" freqassign.DemoApp > "$ROOT/target/demo.log"
echo "[verify] Demo 场景行数：$(wc -l < "$ROOT/target/demo.log")；关键结论："
grep -E '综合最优推荐|结论' "$ROOT/target/demo.log" | sed 's/^/    /'

echo "[verify] ✅ 全部验证通过。"
echo "[verify] 启动 HTTP 服务："
echo "    java -Dfile.encoding=UTF-8 -cp \"$OUT:$ROOT/data:$SCALA_LIB\" freqassign.ServerApp 18080"
