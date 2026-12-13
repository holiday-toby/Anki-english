# 上海初中英语 · 网页背单词

独立静态网页。使用 AnkiDroid 内置牌组中的 840 个词、30 个单元、英式音标、中文释义和原有录音。打开页面即可选择单元，先回忆再翻看释义，评分后按显示的间隔复习。「到期复习」汇总所有单元中已到期的词。

## 生成部署包

在仓库根目录运行。构建只需要 Python 3，无需联网安装依赖。

```sh
python3 web-vocabulary/build.py
```

- `build/outputs/vocabulary-web/` 是可直接部署的站点目录。
- `build/outputs/vocabulary-web.zip` 包含站点和全部 840 段录音。已有部署包时，解压即可跳过构建。
- `build/outputs/vocabulary-web/notices/` 内含词汇来源、录音归属和可编辑的音标数据。

## 本机、手机和平板使用

从仓库根目录启动服务器。

```sh
python3 -m http.server 8000 --bind 0.0.0.0 --directory build/outputs/vocabulary-web
```

电脑访问 `http://localhost:8000/`。手机和平板连接同一个 Wi-Fi 后，访问 `http://电脑的局域网IP:8000/`。使用已解压的部署包时，在包含 `index.html` 的目录运行 `python3 -m http.server 8000 --bind 0.0.0.0` 即可。电脑也可直接在浏览器打开解压后的 `index.html`，直接打开文件时，进度存储取决于浏览器的文件模式设置。

## 部署到静态网站

把解压后的全部文件上传到静态站点的发布目录，保持 `index.html`、`audio/` 等文件的相对位置。支持站点根目录和子目录。所有词和录音均由部署目录直接提供。

通过 HTTPS 或 `localhost` 首次加载后，浏览器可以缓存页面和词汇，已播放的录音也会缓存。通过局域网 HTTP 使用时，保持服务器运行即可，不依赖公网。浏览器可能清理离线缓存，也可用完整部署包在本地访问所有录音。

学习记录保存在当前浏览器和访问地址下。不同设备、不同地址各自记录进度。首次评分间隔为重来 10 分钟、困难 1 天、良好 3 天、简单 7 天。以后根据上次间隔调整，本次实际间隔显示在评分按钮上。

### GitHub Pages 自动发布

推送 `ldh` 上的网页版、词汇数据或内置牌组改动后，工作流会运行构建和测试，随后把生成的站点推送到 `gh-pages`，请求 GitHub Pages 发布并核对发布的提交。现有地址是 [上海初中英语 · 网页背单词](https://holiday-toby.github.io/Anki-english/)。发布进度可在 [GitHub Actions](https://github.com/holiday-toby/Anki-english/actions/workflows/vocabulary-pages.yml) 查看。

GitHub Pages 的发布来源设为 `gh-pages` 分支的根目录。工作流使用 GitHub Actions 内置凭据写入发布分支并请求 Pages 构建。

## 验证

```sh
python3 web-vocabulary/build.py
node --test web-vocabulary/tests/*.test.cjs
```
