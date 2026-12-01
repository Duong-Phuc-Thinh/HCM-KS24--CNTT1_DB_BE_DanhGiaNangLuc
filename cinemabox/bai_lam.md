# Bài làm CinemaBox – Database + Backend

Họ tên:
Mã sinh viên:
Lớp:

## Pha 1 (không dùng AI)

Tự đánh dấu phần đã xong trước mốc 1 (chỉ để GV tham khảo, không thay cho kết quả chấm):

- [x] I1  - [x] I2  - [x] I3  - [x] Endpoint GET /api/bookings/{id}
- [x] F1  - [x] F2  - [x] F3  - [x] API khách hàng (tạo, xem, danh sách, validate, lỗi)

Ghi chú (nếu có): Điền Họ tên, Mã sinh viên, Lớp trước khi nộp bài.

## Pha 2 (được dùng AI)

### Cách bạn chống bán vượt số ghế khi nhiều người đặt cùng lúc

Sử dụng **khoá bi quan mức dòng (`PESSIMISTIC_WRITE` / `SELECT ... FOR UPDATE`)** thông qua `ShowtimeRepository.findByIdForUpdate(showtimeId)` bên trong `@Transactional` của `BookingService.create()`, kết hợp thêm ràng buộc mức CSDL `CONSTRAINT chk_showtimes_available_seats CHECK (available_seats >= 0)` trong `schema.sql`. Chọn cách này thay vì tách 2 transaction (giữ ghế trước rồi thanh toán ngoài transaction) vì nếu tách transaction, giao dịch sắp bị từ chối thanh toán sẽ tạm chiếm mất ghế và làm các request hợp lệ đến cùng lúc bị trả nhầm `409 NOT_ENOUGH_SEATS`; ngoài ra khoá theo từng dòng `showtimes` vẫn cho phép các suất chiếu khác nhau chạy song song. Đã kiểm chứng bằng test `nhieuLuongDongThoiDatMotSuatKhongBanVuot` (30 luồng đặt cùng 1 suất 10 ghế: đúng 5 luồng `201`, 25 luồng `409 NOT_ENOUGH_SEATS`, `available_seats = 0`) và `dongThoiHaiSuatLanThanhToanTuChoiVanDungDuLieuVaMaTraVe` (26 luồng đồng thời trên nhiều suất lẫn thanh toán lỗi).

### Cách bạn hoàn tác khi thanh toán lỗi

Toàn bộ phương thức `BookingService.create()` chạy trong `@Transactional(rollbackFor = Exception.class)`: sau khi khoá dòng `Showtime`, kiểm tra đủ ghế và giảm `availableSeats`, hệ thống gọi `paymentGateway.charge(customerId, totalAmount)`. Khi cổng thanh toán từ chối và ném `PaymentFailedException` (`RuntimeException`), Spring tự động rollback toàn bộ transaction H2 nên `available_seats` giữ nguyên và không có bản ghi `bookings` nào được lưu; `GlobalExceptionHandler` bắt `PaymentFailedException` và trả HTTP `402 PAYMENT_FAILED` đúng định dạng `ApiError`.

### Test bạn đã viết (tên lớp, tên test, mỗi test kiểm tra điều gì)

1. **`SqlVerificationTest`** (`src/test/java/vn/rikkei/cinemabox/SqlVerificationTest.java`):
   - `i1PhimDaiTraDungKetQua`: Kiểm tra câu lệnh `i1_phim_dai.sql` đúng tên cột, tập phim `DRAMA`/`COMEDY` >= 100 phút và thứ tự sắp xếp.
   - `i2SuatTheoGiaTraDungKetQua`: Kiểm tra `i2_suat_theo_gia.sql` đúng tên cột, khoảng giá `[90000, 110000]`, còn ghế và thứ tự sắp xếp.
   - `i3VeDaHuyTraDungKetQua`: Kiểm tra `i3_ve_da_huy.sql` đúng tên cột, lọc vé `CANCELLED` và sắp xếp `created_at DESC`.
   - `f1BangPromotionsKiemTraRangBuoc`: Kiểm tra `f1_promotions.sql` tạo bảng thành công và chặn đủ các ca sai (`code` NULL/trùng/>20 ký tự, `discount_percent` ngoài 1..50, `movie_id` không tồn tại, `valid_to < valid_from`, giá trị mặc định `created_at`).
   - `f2DoanhThuTheoPhongTraDungKetQuaVaKhongBoPhongTrong`: Kiểm tra `f2_doanh_thu_theo_phong.sql` đếm đúng suất chiếu và doanh thu chỉ từ vé `CONFIRMED`, không bỏ sót phòng chưa có suất chiếu hoặc chỉ có vé `CANCELLED`.
   - `f3PhimBanChayTraDungKetQua`: Kiểm tra `f3_phim_ban_chay.sql` đúng tên cột, lọc phim có >= 2 lượt `CONFIRMED` và tổng vé đúng.
2. **`BookingAndCustomerApiTest`** (`src/test/java/vn/rikkei/cinemabox/BookingAndCustomerApiTest.java`):
   - `getBookingDetailSuccessForCancelledAndConfirmed`: Kiểm tra `GET /api/bookings/{id}` trả 200 đủ 7 trường và định dạng `startTime` cho cả vé `CANCELLED` và `CONFIRMED`.
   - `getBookingDetailNotFoundAndInvalidId`: Kiểm tra `404 NOT_FOUND` và `400 BAD_REQUEST` khi `id` sai kiểu.
   - `createCustomerSuccessWithDefaultsAndExplicitGold`: Kiểm tra `POST /api/customers` trả 201, mặc định `STANDARD` và gán `GOLD`.
   - `createCustomerValidationErrorsReturn400WithFieldDetails`: Kiểm tra `400 VALIDATION_FAILED` kèm `details` đúng tên trường khi vi phạm ràng buộc độ dài/rỗng/email/phone/memberLevel.
   - `createCustomerDuplicateEmailReturns409AndMalformedJsonReturns400`: Kiểm tra trùng email trả `409 CONFLICT` và JSON hỏng trả `400 BAD_REQUEST`.
   - `getCustomerByIdSuccessAndNotFound`: Kiểm tra `GET /api/customers/{id}` trả 200 hoặc 404.
   - `listCustomersPaginationSortingAndValidation`: Kiểm tra phân trang mặc định/trang vượt quá/sắp xếp `createdAt` giảm dần và trả `400 BAD_REQUEST` khi `page`/`size` sai.
3. **`BookingConcurrencyAndPaymentTest`** (`src/test/java/vn/rikkei/cinemabox/BookingConcurrencyAndPaymentTest.java`):
   - `datVeHopLeVaGiamGiaGold`: Kiểm tra đặt vé thành công trả 201, giảm 15% làm tròn xuống tới đồng cho khách `GOLD` (biên lẻ `10001 -> 8500`) và trừ đúng `available_seats`.
   - `kiemTraValidationNotFoundVaKhongDuGhe`: Kiểm tra lỗi `400 VALIDATION_FAILED`, `400 BAD_REQUEST` (JSON hỏng), `404 NOT_FOUND` (khách/suất không tồn tại) và `409 NOT_ENOUGH_SEATS` không làm đổi dữ liệu.
   - `thanhToanTuChoiHoanTacDuLieu`: Chứng minh khi `FakePaymentGateway` từ chối (`> 1.000.000`), API trả `402 PAYMENT_FAILED`, `available_seats` được hoàn tác về nguyên trạng và không lưu vé `CONFIRMED`.
   - `huyVeTraGheVaChanHuyLanHai`: Kiểm tra `POST /api/bookings/{id}/cancel` chuyển sang `CANCELLED`, trả lại ghế, huỷ lần 2 trả `409 INVALID_STATE`, không tồn tại trả `404 NOT_FOUND`.
   - `rangBuocDbChanAvailableSeatsAm`: Chứng minh CSDL tự chặn khi cập nhật `available_seats < 0` bằng `CHECK` constraint.
   - `nhieuLuongDongThoiDatMotSuatKhongBanVuot`: 30 luồng đặt đồng thời cùng một suất 10 ghế (`quantity = 2`) — kiểm chứng đúng 5 luồng `201`, 25 luồng `409 NOT_ENOUGH_SEATS`, `available_seats = 0`, mọi vé `CONFIRMED` đều có `payment_ref`.
   - `dongThoiHaiSuatLanThanhToanTuChoiVanDungDuLieuVaMaTraVe`: 26 luồng đặt đồng thời trên 3 suất chiếu lẫn request bị `402 PAYMENT_FAILED` và tranh chấp sát nút — kiểm chứng mã HTTP và tổng ghế khớp tuyệt đối ở cả 3 suất.

### Nhật ký dùng AI

| # | Bạn hỏi AI điều gì | AI gợi ý gì | Bạn giữ / sửa / bỏ, vì sao |
|---|---|---|---|
| 1 | Cách chống bán vượt ghế khi có `FakePaymentGateway` tốn 80ms và có thể từ chối thanh toán | So sánh 2 hướng: (A) `PESSIMISTIC_WRITE` (`SELECT ... FOR UPDATE`) trong 1 `@Transactional` hoặc (B) trừ ghế ở Tx1 rồi bù lại ở Tx2 khi lỗi | **Giữ hướng A**, bỏ hướng B: với hướng B, request lỗi thanh toán tạm trừ ghế trước khi trả lại sẽ làm request hợp lệ đến cùng lúc bị từ chối nhầm `409 NOT_ENOUGH_SEATS`. Đã kiểm chứng qua test đồng thời `dongThoiHaiSuatLanThanhToanTuChoiVanDungDuLieuVaMaTraVe` với 26 luồng chạy song song. |
| 2 | Cách thiết kế test đồng thời lẫn thanh toán lỗi trên cùng suất chiếu | Ban đầu chạy lẫn `qty=5` (402) và `qty=2` (201) khiến khi `qty=2` lấy hết ghế trước thì `qty=5` trả `409` đúng nghiệp vụ thay vì `402`; AI gợi ý dùng đơn giá `1.100.000` với `qty=1` (`STANDARD` bị `402`, `GOLD` giảm 15% còn `935.000` đạt `201`) | **Sửa kịch bản test** theo gợi ý để kiểm chứng tách bạch được cả trường hợp dư ghế lẫn tranh chấp hết ghế; giữ nguyên logic kiểm tra đủ ghế trước khi gọi cổng thanh toán. |
| 3 | Cách tính giảm giá 15% cho khách `GOLD` và ràng buộc DB cho `available_seats` | Dùng số nguyên `(baseAmount * 85) / 100` để tránh sai số dấu phẩy động và thêm `CHECK (available_seats >= 0)` vào `schema.sql` | **Giữ nguyên** cả hai: phép chia nguyên khớp làm tròn xuống tới đồng (kiểm chứng với giá `10001` cho kết quả `8500`), và `rangBuocDbChanAvailableSeatsAm` chứng minh DB tự chặn khi cập nhật âm. |
