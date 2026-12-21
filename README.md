# Chess Makatsu (v2.0)

Ứng dụng Android **Java thuần (zero external dependencies)**, `compileSdk 34`, `minSdk 26`, `targetSdk 34`, tích hợp **Stockfish 19 (SFNNv16)** chạy ổn định trên **Android 10–17+ (SELinux W^X)**.

## Build tự động bằng GitHub Actions
1. Push thư mục này lên repository GitHub (nhánh `main` hoặc `master`).
2. Workflow `.github/workflows/build.yml` sẽ tự động:
   - Thiết lập **Java 17** và **Gradle 8.7**.
   - Tải `stockfish-android-arm64-universal.tar.gz` từ release `sf_19` của `official-stockfish/Stockfish`.
   - Giải nén binary lớn nhất đổi tên thành `app/src/main/jniLibs/arm64-v8a/libstockfish.so` (`chmod 755`).
   - Build Debug APK và upload artifact `ChessMakatsu-debug-apk`.

## Kiến trúc chính
- `BoardDetector`: Quét mịn `100% → 78%` (bước `w / 90`), hỗ trợ màn hình dọc, ngang & split-screen, tự cắt viền ngoài đồng màu tối đa `24px`/bên, snap X/Y bằng tổng độ tương phản RGB trên 7 đường kẻ ngang/dọc trong bàn cờ (lấy mẫu `0.18` và `0.82`), khóa ổn định (`>= 6` frame mất bàn cờ mới quét lại).
- `PieceClassifier` & `HeuristicPieceClassifier`: Interface mở rộng được cho template matching hoặc TFLite CNN (~500KB). Bản heuristic lấy mẫu an toàn `[0.08..0.92]`, nền median biên, tách màu Trắng/Đen bằng `lum70 >= 165` + `avgLum > 140`, mặt nạ `skipped[][]` cho nhãn & mũi tên xanh, tính `asymClean` quanh tâm bounding-box của chính quân cờ và mirror nửa phải sang góc trên trái bị che.
- `PieceRecognizer`: Siết chặt `tryMatchStartingPosition()` (`topOcc == 16 && botOcc == 16 && midOcc == 0`).
- `ChessRules`: `validatePosition()` kiểm tra `wK==1, bK==1, wTot<=16, bTot<=16, wP<=8, bP<=8`, cấm tốt ở hàng 1/8, cấm bên không đi đang bị chiếu.
- `GameStateTracker`: FSM 2 trạng thái `MY_TURN` / `WAIT_OPPONENT`, giữ `exactCanonBoard`, watchdog ván mới, chặn spam `SYNC` khi vị trí trùng khớp, cooldown `2.5s` sau mỗi lỗi.
- `StockfishEngine`: Thực thi từ `nativeLibraryDir/libstockfish.so` với `directory(filesDir)`, không ghi đè `EvalFile`, bắt `info string CRITICAL ERROR` (`destroyForcibly()` + lưu `lastError`), `readLineWithTimeout` không chặn vô hạn, cache `multiPv + "|" + fen`.
- `OverlayRenderer`, `OverlayView`, `FloatingPillView`: Vẽ nhãn ngay cả khi `exactCanonBoard == null`, scale theo kích thước ô cờ & mật độ màn hình, eval bar, nút `Nhãn✓` xanh dương & `Tiếp tục` vàng.
- `MainActivity`: Bật/tắt quét, thời gian nghĩ `250ms–3000ms`, MultiPV `1–3`, chọn/hiệu chỉnh bộ quân cờ, bật/tắt eval bar & nhãn, xem/copy log chẩn đoán.
