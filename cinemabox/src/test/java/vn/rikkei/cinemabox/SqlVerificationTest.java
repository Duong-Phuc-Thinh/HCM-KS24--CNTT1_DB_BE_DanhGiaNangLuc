package vn.rikkei.cinemabox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSetMetaData;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class SqlVerificationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private String readSql(String relativePath) throws IOException {
        String raw = Files.readString(Path.of("sql", relativePath), StandardCharsets.UTF_8);
        StringBuilder cleaned = new StringBuilder();
        for (String line : raw.split("\\R")) {
            if (!line.stripLeading().startsWith("--")) {
                cleaned.append(line).append('\n');
            }
        }
        String sql = cleaned.toString().trim();
        if (sql.endsWith(";")) {
            sql = sql.substring(0, sql.length() - 1).trim();
        }
        return sql;
    }

    private List<String> columnLabels(String sql) {
        return jdbcTemplate.query(sql, rs -> {
            ResultSetMetaData meta = rs.getMetaData();
            List<String> cols = new ArrayList<>();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                cols.add(meta.getColumnLabel(i).toLowerCase());
            }
            return cols;
        });
    }

    @Test
    void i1PhimDaiTraDungKetQua() throws Exception {
        String sql = readSql("intern/i1_phim_dai.sql");
        assertThat(columnLabels(sql)).containsExactly("title", "genre", "duration_min");

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql);
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0).get("title")).isEqualTo("Lời Hứa Năm Ấy");
        assertThat(rows.get(1).get("title")).isEqualTo("Ba Chàng Ngốc Ở Đà Lạt");
        assertThat(rows.get(2).get("title")).isEqualTo("Nụ Cười Mùa Thu");
    }

    @Test
    void i2SuatTheoGiaTraDungKetQua() throws Exception {
        String sql = readSql("intern/i2_suat_theo_gia.sql");
        assertThat(columnLabels(sql)).containsExactly("title", "room_name", "start_time", "price");

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql);
        assertThat(rows).hasSize(3);
        assertThat(((Number) rows.get(0).get("price")).longValue()).isEqualTo(110000L);
        assertThat(((Number) rows.get(1).get("price")).longValue()).isEqualTo(100000L);
        assertThat(((Number) rows.get(2).get("price")).longValue()).isEqualTo(90000L);
    }

    @Test
    void i3VeDaHuyTraDungKetQua() throws Exception {
        String sql = readSql("intern/i3_ve_da_huy.sql");
        assertThat(columnLabels(sql)).containsExactly("booking_id", "full_name", "email", "title", "created_at");

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql);
        assertThat(rows).hasSize(2);
        assertThat(((Number) rows.get(0).get("booking_id")).longValue()).isEqualTo(8L);
        assertThat(((Number) rows.get(1).get("booking_id")).longValue()).isEqualTo(3L);
    }

    @Test
    void f2DoanhThuTheoPhongTraDungKetQuaVaKhongBoPhongTrong() throws Exception {
        String sql = readSql("fresher/f2_doanh_thu_theo_phong.sql");
        assertThat(columnLabels(sql)).containsExactly("room_name", "so_suat", "doanh_thu");

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql);
        assertThat(rows).hasSize(4);

        // Thêm phòng mới chưa có suất chiếu và phòng mới chỉ có vé CANCELLED
        jdbcTemplate.update("INSERT INTO rooms (name, total_seats) VALUES ('Phòng Trống A', 50)");
        Long emptyRoomId = jdbcTemplate.queryForObject(
                "SELECT id FROM rooms WHERE name = 'Phòng Trống A'", Long.class);
        jdbcTemplate.update("INSERT INTO rooms (name, total_seats) VALUES ('Phòng Trống B', 50)");
        Long cancelledOnlyRoomId = jdbcTemplate.queryForObject(
                "SELECT id FROM rooms WHERE name = 'Phòng Trống B'", Long.class);
        jdbcTemplate.update(
                "INSERT INTO showtimes (movie_id, room_id, start_time, price, available_seats) VALUES (1, ?, '2026-12-10 10:00:00', 100000, 50)",
                cancelledOnlyRoomId);
        Long showtimeId = jdbcTemplate.queryForObject(
                "SELECT id FROM showtimes WHERE room_id = ?", Long.class, cancelledOnlyRoomId);
        jdbcTemplate.update(
                "INSERT INTO bookings (customer_id, showtime_id, quantity, total_amount, status) VALUES (1, ?, 2, 200000, 'CANCELLED')",
                showtimeId);

        List<Map<String, Object>> rowsWithEmpty = jdbcTemplate.queryForList(sql);
        assertThat(rowsWithEmpty).hasSize(6);

        Map<String, Object> roomA = rowsWithEmpty.stream()
                .filter(r -> "Phòng Trống A".equals(r.get("room_name")))
                .findFirst().orElseThrow();
        assertThat(((Number) roomA.get("so_suat")).longValue()).isEqualTo(0L);
        assertThat(((Number) roomA.get("doanh_thu")).longValue()).isEqualTo(0L);

        Map<String, Object> roomB = rowsWithEmpty.stream()
                .filter(r -> "Phòng Trống B".equals(r.get("room_name")))
                .findFirst().orElseThrow();
        assertThat(((Number) roomB.get("so_suat")).longValue()).isEqualTo(1L);
        assertThat(((Number) roomB.get("doanh_thu")).longValue()).isEqualTo(0L);
        assertThat(emptyRoomId).isNotNull();
    }

    @Test
    void f3PhimBanChayTraDungKetQua() throws Exception {
        String sql = readSql("fresher/f3_phim_ban_chay.sql");
        assertThat(columnLabels(sql)).containsExactly("title", "so_luot_dat", "tong_ve");

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql);
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0).get("title")).isEqualTo("Biệt Đội Sấm Sét");
        assertThat(((Number) rows.get(0).get("so_luot_dat")).longValue()).isEqualTo(3L);
        assertThat(((Number) rows.get(0).get("tong_ve")).longValue()).isEqualTo(9L);
        assertThat(rows.get(1).get("title")).isEqualTo("Hành Tinh Cát Đỏ");
        assertThat(((Number) rows.get(1).get("so_luot_dat")).longValue()).isEqualTo(2L);
        assertThat(((Number) rows.get(1).get("tong_ve")).longValue()).isEqualTo(8L);
        assertThat(rows.get(2).get("title")).isEqualTo("Nụ Cười Mùa Thu");
        assertThat(((Number) rows.get(2).get("so_luot_dat")).longValue()).isEqualTo(2L);
        assertThat(((Number) rows.get(2).get("tong_ve")).longValue()).isEqualTo(3L);
    }

    @Test
    void f1BangPromotionsKiemTraRangBuoc() throws Exception {
        String createSql = readSql("fresher/f1_promotions.sql");
        jdbcTemplate.execute("DROP TABLE IF EXISTS promotions");
        jdbcTemplate.execute(createSql);

        try {
            // Hop le: co movie_id, discount = 1, valid_to == valid_from, mac dinh created_at
            jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) "
                            + "VALUES ('SALE01', 1, 1, '2026-12-01', '2026-12-01')");
            // Hop le: movie_id NULL, discount = 50
            jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) "
                            + "VALUES ('SALE50', 50, NULL, '2026-12-01', '2026-12-31')");

            Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM promotions", Integer.class);
            assertThat(count).isEqualTo(2);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT created_at FROM promotions WHERE code = 'SALE01'", Object.class)).isNotNull();

            // Trung code
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, valid_from, valid_to) "
                            + "VALUES ('SALE01', 10, '2026-12-01', '2026-12-05')"))
                    .isInstanceOf(DataAccessException.class);

            // code NULL
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, valid_from, valid_to) "
                            + "VALUES (NULL, 10, '2026-12-01', '2026-12-05')"))
                    .isInstanceOf(DataAccessException.class);

            // code dai hon 20 ky tu
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, valid_from, valid_to) "
                            + "VALUES ('123456789012345678901', 10, '2026-12-01', '2026-12-05')"))
                    .isInstanceOf(DataAccessException.class);

            // discount < 1 hoac > 50
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, valid_from, valid_to) "
                            + "VALUES ('ZERO', 0, '2026-12-01', '2026-12-05')"))
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, valid_from, valid_to) "
                            + "VALUES ('OVER50', 51, '2026-12-01', '2026-12-05')"))
                    .isInstanceOf(DataAccessException.class);

            // movie_id khong ton tai
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) "
                            + "VALUES ('BADMOVIE', 10, 99999, '2026-12-01', '2026-12-05')"))
                    .isInstanceOf(DataAccessException.class);

            // valid_to < valid_from
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, valid_from, valid_to) "
                            + "VALUES ('BADDATE', 10, '2026-12-10', '2026-12-05')"))
                    .isInstanceOf(DataAccessException.class);
        } finally {
            jdbcTemplate.execute("DROP TABLE IF EXISTS promotions");
        }
    }
}
