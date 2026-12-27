# ProfileTrace

在启动 Spring Boot 应用前，对比两套配置，或查清某个配置键的最终值从哪个文件、哪一行来，以及它覆盖了哪些定义。

[English](README.md) · [Apache-2.0](LICENSE)

```console
$ java -jar target/profiletrace.jar why --dir examples/demo --profiles prod --show-values billing.dry-run
billing.dry-run [prod,observability]
  effective   "false"  application-prod.yml:2
  winner      "false"  application-prod.yml:2
  overridden  "true"  application.yml:9
```

ProfileTrace 直接使用 [Spring Boot 的 Config Data 加载器](https://docs.spring.io/spring-boot/reference/features/external-config.html) 处理 profile、导入和覆盖顺序。

## 下载运行

下载 [`profiletrace.jar`](https://github.com/Hhaizhr/profiletrace/releases/latest/download/profiletrace.jar)，用 Java 17 或更新版本运行 `java -jar profiletrace.jar --help`。

## 从源码体验示例

使用 JDK 17 或更新版本。首次构建时，Maven Wrapper 会下载 Maven。Windows 下把 `./mvnw` 换成 `mvnw.cmd`。

```sh
./mvnw -B -ntp verify
java -jar target/profiletrace.jar diff --dir examples/demo --from staging --to prod --show-values
```

示例中，`billing.endpoint` 的定义始终在公共配置的同一行，但它引用的 `billing.host` 在 staging 和 prod 下不同，因此最终 URL 也不同。

## 在自己的项目中使用

```sh
# 查看 prod 下 server.port 的来源和覆盖顺序
java -jar target/profiletrace.jar why --profiles prod server.port

# 指定检查的配置键。有变化时返回退出码 1
java -jar target/profiletrace.jar diff --from staging --to prod \
  --key billing.dry-run --fail-on-change --json

# 用相同的 profile 对比两个版本的配置目录
java -jar target/profiletrace.jar diff \
  --dir ../baseline/src/main/resources --to-dir src/main/resources \
  --from prod --to prod --fail-on-change
```

默认目录为 `src/main/resources`。多个 profile 用逗号连接，例如 `--profiles prod,region-eu`。省略时采用配置声明的 active 或 default profile。

默认只展示键、来源和变动情况，配置值和占位符表达式会隐藏。`--show-values` 会打开值输出。`why` 找不到键时返回 1，`diff --fail-on-change` 发现差异时返回 1，参数或加载错误返回 2。

首版使用 Spring Boot 4.2.1，覆盖 YAML、properties、profile 覆盖、多文档配置、profile 组和本地导入。命令按文件里的扁平键精确匹配，例如 `app.hosts[0]`。分析范围是文件配置。运行时环境变量、JVM 属性、远程配置中心和应用代码中的赋值需要单独考虑。缺失或循环引用的占位符会标为 `unresolved`。

运行 `java -jar target/profiletrace.jar --help` 查看全部选项。
