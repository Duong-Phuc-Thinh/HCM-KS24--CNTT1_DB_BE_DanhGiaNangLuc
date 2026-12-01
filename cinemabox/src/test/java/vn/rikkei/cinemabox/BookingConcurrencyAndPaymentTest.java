package vn.rikkei.cinemabox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.annotation.DirtiesContext.ClassMode;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@DirtiesContext(classMode = ClassMode.AFTER_CLASS)
class BookingConcurrencyAndPaymentTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long insertIsolatedShowtime(long price, int availableSeats) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO showtimes (movie_id, room_id, start_time, price, available_seats) "
                            + "VALUES (1, 1, '2026-12-20 19:00:00', ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, price);
            ps.setInt(2, availableSeats);
            return ps;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    private ResponseEntity<Map> postBooking(long customerId, long showtimeId, int quantity) {
        Map<String, Object> body = Map.of(
                "customerId", customerId,
                "showtimeId", showtimeId,
                "quantity", quantity);
        return rest.postForEntity("/api/bookings", body, Map.class);
    }

    @Test
    void datVeHopLeVaGiamGiaGold() {
        long showtimeId = insertIsolatedShowtime(10001L, 10);

        // Khach STANDARD (id=2): 2 * 10001 = 20002
        ResponseEntity<Map> stdRes = postBooking(2L, showtimeId, 2);
        assertThat(stdRes.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(((Number) stdRes.getBody().get("totalAmount")).longValue()).isEqualTo(20002L);
        assertThat(stdRes.getBody().get("status")).isEqualTo("CONFIRMED");
        assertThat((String) stdRes.getBody().get("paymentRef")).startsWith("PAY-");

        // Khach GOLD (id=1): giam 15% lam tron xuong (10001 * 85 / 100 = 8500)
        ResponseEntity<Map> goldRes = postBooking(1L, showtimeId, 1);
        assertThat(goldRes.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(((Number) goldRes.getBody().get("totalAmount")).longValue()).isEqualTo(8500L);

        Integer remaining = jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = ?", Integer.class, showtimeId);
        assertThat(remaining).isEqualTo(7);
    }

    @Test
    void kiemTraValidationNotFoundVaKhongDuGhe() {
        long showtimeId = insertIsolatedShowtime(100000L, 2);

        ResponseEntity<Map> invalidQty = postBooking(2L, showtimeId, 0);
        assertThat(invalidQty.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(invalidQty.getBody().get("error")).isEqualTo("VALIDATION_FAILED");

        ResponseEntity<Map> overMaxQty = postBooking(2L, showtimeId, 9);
        assertThat(overMaxQty.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(overMaxQty.getBody().get("error")).isEqualTo("VALIDATION_FAILED");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<Map> badJson = rest.postForEntity(
                "/api/bookings", new HttpEntity<>("{ bad json", headers), Map.class);
        assertThat(badJson.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badJson.getBody().get("error")).isEqualTo("BAD_REQUEST");

        ResponseEntity<Map> missingCustomer = postBooking(99999L, showtimeId, 1);
        assertThat(missingCustomer.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(missingCustomer.getBody().get("error")).isEqualTo("NOT_FOUND");

        ResponseEntity<Map> missingShowtime = postBooking(2L, 99999L, 1);
        assertThat(missingShowtime.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(missingShowtime.getBody().get("error")).isEqualTo("NOT_FOUND");

        ResponseEntity<Map> notEnough = postBooking(2L, showtimeId, 3);
        assertThat(notEnough.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(notEnough.getBody().get("error")).isEqualTo("NOT_ENOUGH_SEATS");

        Integer remaining = jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = ?", Integer.class, showtimeId);
        assertThat(remaining).isEqualTo(2);
    }

    @Test
    void thanhToanBiTuChoiHoanTacDuLieu() {
        long showtimeId = insertIsolatedShowtime(250000L, 10);

        ResponseEntity<Map> failed = postBooking(2L, showtimeId, 5);
        assertThat(failed.getStatusCode()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
        assertThat(failed.getBody().get("status")).isEqualTo(402);
        assertThat(failed.getBody().get("error")).isEqualTo("PAYMENT_FAILED");

        Integer remaining = jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = ?", Integer.class, showtimeId);
        assertThat(remaining).isEqualTo(10);

        Integer confirmedCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED'",
                Integer.class, showtimeId);
        assertThat(confirmedCount).isEqualTo(0);

        ResponseEntity<Map> ok = postBooking(2L, showtimeId, 4);
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    @Test
    void huyVeTraGheVaChanHuyLanHai() {
        long showtimeId = insertIsolatedShowtime(100000L, 10);

        ResponseEntity<Map> created = postBooking(2L, showtimeId, 3);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long bookingId = ((Number) created.getBody().get("id")).longValue();

        ResponseEntity<Map> cancelled = rest.postForEntity(
                "/api/bookings/" + bookingId + "/cancel", null, Map.class);
        assertThat(cancelled.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(cancelled.getBody().get("status")).isEqualTo("CANCELLED");

        Integer remaining = jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = ?", Integer.class, showtimeId);
        assertThat(remaining).isEqualTo(10);

        ResponseEntity<Map> cancelAgain = rest.postForEntity(
                "/api/bookings/" + bookingId + "/cancel", null, Map.class);
        assertThat(cancelAgain.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(cancelAgain.getBody().get("error")).isEqualTo("INVALID_STATE");

        ResponseEntity<Map> cancelMissing = rest.postForEntity(
                "/api/bookings/999999/cancel", null, Map.class);
        assertThat(cancelMissing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(cancelMissing.getBody().get("error")).isEqualTo("NOT_FOUND");
    }

    @Test
    void rangBuocDbChanAvailableSeatsAm() {
        long showtimeId = insertIsolatedShowtime(90000L, 1);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE showtimes SET available_seats = -1 WHERE id = ?", showtimeId))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void nhieuLuongDongThoiDatMotSuatKhongBanVuot() throws Exception {
        long showtimeId = insertIsolatedShowtime(100000L, 10);
        int threads = 30;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<ResponseEntity<Map>>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            Callable<ResponseEntity<Map>> task = () -> {
                startGate.await();
                return postBooking(2L, showtimeId, 2);
            };
            futures.add(pool.submit(task));
        }

        startGate.countDown();
        int createdCount = 0;
        int notEnoughCount = 0;
        for (Future<ResponseEntity<Map>> f : futures) {
            ResponseEntity<Map> res = f.get(20, TimeUnit.SECONDS);
            if (res.getStatusCode() == HttpStatus.CREATED) {
                createdCount++;
            } else if (res.getStatusCode() == HttpStatus.CONFLICT
                    && "NOT_ENOUGH_SEATS".equals(res.getBody().get("error"))) {
                notEnoughCount++;
            } else {
                throw new AssertionError("Trang thai khong mong doi: " + res.getStatusCode() + " " + res.getBody());
            }
        }
        pool.shutdown();

        assertThat(createdCount).isEqualTo(5);
        assertThat(notEnoughCount).isEqualTo(25);

        Integer remaining = jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = ?", Integer.class, showtimeId);
        assertThat(remaining).isEqualTo(0);

        Integer soldTickets = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(quantity), 0) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED'",
                Integer.class, showtimeId);
        assertThat(soldTickets).isEqualTo(10);

        Integer missingPaymentRef = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED' "
                        + "AND (payment_ref IS NULL OR TRIM(payment_ref) = '')",
                Integer.class, showtimeId);
        assertThat(missingPaymentRef).isEqualTo(0);
    }

    @Test
    void dongThoiHaiSuatLanThanhToanTuChoiVanDungDuLieuVaMaTraVe() throws Exception {
        long showtimeA = insertIsolatedShowtime(1_100_000L, 10);
        long showtimeB = insertIsolatedShowtime(100_000L, 5);
        long showtimeC = insertIsolatedShowtime(1_100_000L, 3);

        ExecutorService pool = Executors.newFixedThreadPool(26);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<ResponseEntity<Map>>> futuresAGold = new ArrayList<>();
        List<Future<ResponseEntity<Map>>> futuresAStd = new ArrayList<>();
        List<Future<ResponseEntity<Map>>> futuresB = new ArrayList<>();
        List<Future<ResponseEntity<Map>>> futuresCGold = new ArrayList<>();
        List<Future<ResponseEntity<Map>>> futuresCStd = new ArrayList<>();

        for (int i = 0; i < 4; i++) {
            futuresAGold.add(pool.submit(() -> {
                startGate.await();
                return postBooking(1L, showtimeA, 1);
            }));
            futuresAStd.add(pool.submit(() -> {
                startGate.await();
                return postBooking(2L, showtimeA, 1);
            }));
        }
        for (int i = 0; i < 8; i++) {
            futuresB.add(pool.submit(() -> {
                startGate.await();
                return postBooking(2L, showtimeB, 1);
            }));
        }
        for (int i = 0; i < 5; i++) {
            futuresCGold.add(pool.submit(() -> {
                startGate.await();
                return postBooking(1L, showtimeC, 1);
            }));
            futuresCStd.add(pool.submit(() -> {
                startGate.await();
                return postBooking(2L, showtimeC, 1);
            }));
        }

        startGate.countDown();

        for (Future<ResponseEntity<Map>> f : futuresAGold) {
            ResponseEntity<Map> res = f.get(20, TimeUnit.SECONDS);
            assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        }
        for (Future<ResponseEntity<Map>> f : futuresAStd) {
            ResponseEntity<Map> res = f.get(20, TimeUnit.SECONDS);
            assertThat(res.getStatusCode()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
            assertThat(res.getBody().get("error")).isEqualTo("PAYMENT_FAILED");
        }

        int bCreated = 0;
        int bRejected = 0;
        for (Future<ResponseEntity<Map>> f : futuresB) {
            ResponseEntity<Map> res = f.get(20, TimeUnit.SECONDS);
            if (res.getStatusCode() == HttpStatus.CREATED) {
                bCreated++;
            } else {
                assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(res.getBody().get("error")).isEqualTo("NOT_ENOUGH_SEATS");
                bRejected++;
            }
        }
        assertThat(bCreated).isEqualTo(5);
        assertThat(bRejected).isEqualTo(3);

        int cCreated = 0;
        int cGoldRejected = 0;
        for (Future<ResponseEntity<Map>> f : futuresCGold) {
            ResponseEntity<Map> res = f.get(20, TimeUnit.SECONDS);
            if (res.getStatusCode() == HttpStatus.CREATED) {
                cCreated++;
            } else {
                assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(res.getBody().get("error")).isEqualTo("NOT_ENOUGH_SEATS");
                cGoldRejected++;
            }
        }
        for (Future<ResponseEntity<Map>> f : futuresCStd) {
            ResponseEntity<Map> res = f.get(20, TimeUnit.SECONDS);
            assertThat(res.getStatusCode()).isIn(HttpStatus.PAYMENT_REQUIRED, HttpStatus.CONFLICT);
        }
        pool.shutdown();

        assertThat(cCreated).isEqualTo(3);
        assertThat(cGoldRejected).isEqualTo(2);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = ?", Integer.class, showtimeA)).isEqualTo(6);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = ?", Integer.class, showtimeB)).isEqualTo(0);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = ?", Integer.class, showtimeC)).isEqualTo(0);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(quantity), 0) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED'",
                Integer.class, showtimeA)).isEqualTo(4);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(quantity), 0) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED'",
                Integer.class, showtimeB)).isEqualTo(5);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(quantity), 0) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED'",
                Integer.class, showtimeC)).isEqualTo(3);
    }
}
