import Foundation
import Vision
import ImageIO

// Inputs are local, EXIF-corrected thumbnails. Only derived counts and flags leave this process.
let files = Array(CommandLine.arguments.dropFirst())
for file in files {
    autoreleasepool {
        var result: [String: Any] = ["path": file]
        do {
            let request = VNRecognizeTextRequest()
            request.recognitionLevel = .accurate
            request.recognitionLanguages = ["zh-Hans", "en-US"]
            request.usesLanguageCorrection = false
            let begin = Date()
            try VNImageRequestHandler(url: URL(fileURLWithPath: file), options: [:]).perform([request])
            let observations = request.results ?? []
            var lines = 0, chars = 0, area = 0.0, uiHits = Set<String>(), sensitive = false, statusTime = false
            let uiWords = ["返回", "搜索", "设置", "发送", "消息", "通讯录", "发现", "我的", "取消", "确认", "首页", "评论", "分享", "复制", "登录", "下载", "关注", "点赞", "编辑", "转发", "微信", "支付", "订单", "back", "search", "settings", "send", "cancel", "login", "sign in"]
            let secretWords = ["身份证", "公民身份号码", "银行卡", "银行交易流水", "支付成功", "增值税发票"]
            for item in observations {
                guard let candidate = item.topCandidates(1).first, candidate.confidence >= 0.3 else { continue }
                let text = candidate.string.lowercased()
                lines += 1; chars += text.count
                area += Double(item.boundingBox.width * item.boundingBox.height)
                for word in uiWords where text.contains(word) { uiHits.insert(word) }
                if secretWords.contains(where: { text.contains($0) }) { sensitive = true }
                if text.range(of: "[1-9][0-9]{5}(19|20)[0-9]{2}[01][0-9][0-3][0-9][0-9]{3}[0-9x]", options: .regularExpression) != nil { sensitive = true }
                if item.boundingBox.midY > 0.87 && text.range(of: "[0-2]?[0-9][:：][0-5][0-9]", options: .regularExpression) != nil { statusTime = true }
            }
            result.merge(["lines": lines, "characters": chars, "text_area": min(area, 1.0), "ui_word_count": uiHits.count, "sensitive": sensitive, "status_time": statusTime, "ms": Date().timeIntervalSince(begin) * 1000]) { _, new in new }
        } catch { result["error"] = error.localizedDescription }
        if let data = try? JSONSerialization.data(withJSONObject: result, options: [.sortedKeys]), let json = String(data: data, encoding: .utf8) { print(json); fflush(stdout) }
    }
}
