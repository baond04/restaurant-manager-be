-- Cơ cấu nhân sự demo: 1 Quản trị, 2 Quản lý, 5 Thu ngân, 20 Bếp có tài khoản.
-- Phục vụ không dùng hệ thống: không vai trò, không mật khẩu, chỉ có trong danh sách nhân viên (chấm công, xếp ca).

-- Vai trò "Nhân viên" chỉ còn thu ngân dùng: đổi mã, tên cho đúng việc
update roles set code = 'CASHIER', name = 'Thu ngân',
    description = 'Sơ đồ bàn, gọi món hộ khách, đặt bàn, yêu cầu của khách, thu tiền.'
where code = 'STAFF';

-- 5 thu ngân: 2 thu ngân có sẵn, 2 "Nhân viên" chuyển thành thu ngân, thêm 1 người
update users set position = 'Thu ngân' where email in ('thao.pham5@nhahang.vn', 'nam.nguyen6@nhahang.vn');

-- Phục vụ: gỡ vai trò và mật khẩu (không đăng nhập được), vẫn giữ trong danh sách nhân viên
update users set role_id = null, password_hash = null where kind = 'STAFF' and position = 'Phục vụ';

insert into users (kind, role_id, full_name, position, email, phone, password_hash, status, work_status, hire_date, created_at)
select 'STAFF', r.id, v.full_name, v.position, v.email, v.phone,
       (select password_hash from users where email = 'linh.do3@nhahang.vn'), -- cùng mật khẩu demo
       'ACTIVE', 'WORKING', v.hire_date::date, v.hire_date::timestamptz
from (values
    ('CASHIER', 'Trịnh Mai Anh', 'Thu ngân', 'anh.trinh15@nhahang.vn', '0927000015', '2025-03-12'),
    ('KITCHEN', 'Phan Văn Lộc', 'Bếp phó', 'loc.phan16@nhahang.vn', '0927000016', '2024-06-02'),
    ('KITCHEN', 'Lương Minh Đức', 'Bếp nóng', 'duc.luong17@nhahang.vn', '0927000017', '2024-09-15'),
    ('KITCHEN', 'Tạ Quang Huy', 'Bếp nóng', 'huy.ta18@nhahang.vn', '0927000018', '2025-01-08'),
    ('KITCHEN', 'Đinh Thị Lan', 'Bếp nóng', 'lan.dinh19@nhahang.vn', '0927000019', '2025-02-20'),
    ('KITCHEN', 'Hồ Văn Sơn', 'Bếp nướng', 'son.ho20@nhahang.vn', '0927000020', '2024-11-03'),
    ('KITCHEN', 'Kiều Anh Tuấn', 'Bếp nướng', 'tuan.kieu21@nhahang.vn', '0927000021', '2025-04-17'),
    ('KITCHEN', 'Âu Thị Ngọc', 'Bếp lạnh', 'ngoc.au22@nhahang.vn', '0927000022', '2024-12-01'),
    ('KITCHEN', 'Quách Văn Phúc', 'Bếp lạnh', 'phuc.quach23@nhahang.vn', '0927000023', '2025-05-26'),
    ('KITCHEN', 'Thân Thị Hạnh', 'Bếp lẩu', 'hanh.than24@nhahang.vn', '0927000024', '2025-03-30'),
    ('KITCHEN', 'Văn Đức Thắng', 'Bếp lẩu', 'thang.van25@nhahang.vn', '0927000025', '2025-07-09'),
    ('KITCHEN', 'La Thị Hồng', 'Bếp bánh, tráng miệng', 'hong.la26@nhahang.vn', '0927000026', '2024-10-21'),
    ('KITCHEN', 'Mạc Văn Toàn', 'Phụ bếp', 'toan.mac27@nhahang.vn', '0927000027', '2025-08-14'),
    ('KITCHEN', 'Ninh Thị Thu', 'Phụ bếp', 'thu.ninh28@nhahang.vn', '0927000028', '2025-09-02'),
    ('KITCHEN', 'Khúc Văn Bình', 'Phụ bếp', 'binh.khuc29@nhahang.vn', '0927000029', '2026-01-11'),
    ('KITCHEN', 'Lạc Thị Vân', 'Phụ bếp', 'van.lac30@nhahang.vn', '0927000030', '2026-03-05'),
    ('KITCHEN', 'Chu Minh Khoa', 'Sơ chế', 'khoa.chu31@nhahang.vn', '0927000031', '2025-06-19'),
    ('KITCHEN', 'Giáp Thị Nga', 'Sơ chế', 'nga.giap32@nhahang.vn', '0927000032', '2025-10-27')
) as v(role_code, full_name, position, email, phone, hire_date)
join roles r on r.code = v.role_code;
