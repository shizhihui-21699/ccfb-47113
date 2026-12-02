ThisBuild / organization := "org.freqassign"
ThisBuild / version := "1.0.0"
ThisBuild / scalaVersion := "2.13.16"
ThisBuild / scalacOptions ++= Seq("-deprecation", "-feature", "-unchecked")

lazy val root = (project in file("."))
  .settings(
    name := "freq-assign-service",
    // 零第三方依赖：HTTP 服务使用 JDK 内置 com.sun.net.httpserver，JSON 为自带极简实现。
    // 注意：不要写 `libraryDependencies := Seq.empty`，那会覆盖 sbt 按 scalaVersion
    // 自动加入的 scala-library；无外部依赖时保持默认即可。
    Compile / mainClass := Some("freqassign.DemoApp"),
    // data/ 下的虚构频段数据同时作为 classpath 资源（sbt run / 打包后可直接加载）。
    Compile / resourceDirectories += baseDirectory.value / "data",
    Test / fork := false
  )
