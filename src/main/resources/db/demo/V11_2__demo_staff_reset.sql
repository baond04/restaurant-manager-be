-- Danh sách nhân viên demo làm lại: 1 Quản trị, 2 Quản lý, 3 Thu ngân, 10 Đầu bếp, 20 Phục vụ.
-- Chức vụ chỉ còn 5 loại trên, không chia bếp chính, phụ bếp... Phục vụ không có tài khoản hệ thống.
-- Sửa tại chỗ thay vì xóa: đơn, hóa đơn, lịch ca, phiếu kho cũ vẫn trỏ tới đúng người. Khách hàng giữ nguyên.

update users set position = 'Quản trị' where email = 'thong.admin0@nhahang.vn';
update users set position = 'Quản lý' where email in ('quan.le1@nhahang.vn', 'ha.tran2@nhahang.vn');

update users set role_id = (select id from roles where code = 'CASHIER'), position = 'Thu ngân'
where email in ('linh.do3@nhahang.vn', 'chau.ngo4@nhahang.vn', 'thao.pham5@nhahang.vn');

update users set role_id = (select id from roles where code = 'KITCHEN'), position = 'Đầu bếp'
where email in ('hung.vu10@nhahang.vn', 'tien.dang11@nhahang.vn', 'tam.ly12@nhahang.vn', 'loc.phan16@nhahang.vn', 'duc.luong17@nhahang.vn',
                'huy.ta18@nhahang.vn', 'lan.dinh19@nhahang.vn', 'son.ho20@nhahang.vn', 'tuan.kieu21@nhahang.vn', 'ngoc.au22@nhahang.vn');

-- Mọi nhân viên còn lại là phục vụ: không vai trò, không mật khẩu (không đăng nhập được), đang làm việc
update users set role_id = null, password_hash = null, position = 'Phục vụ', status = 'ACTIVE', work_status = 'WORKING'
where kind = 'STAFF' and email not in (
    'thong.admin0@nhahang.vn', 'quan.le1@nhahang.vn', 'ha.tran2@nhahang.vn',
    'linh.do3@nhahang.vn', 'chau.ngo4@nhahang.vn', 'thao.pham5@nhahang.vn',
    'hung.vu10@nhahang.vn', 'tien.dang11@nhahang.vn', 'tam.ly12@nhahang.vn', 'loc.phan16@nhahang.vn', 'duc.luong17@nhahang.vn',
    'huy.ta18@nhahang.vn', 'lan.dinh19@nhahang.vn', 'son.ho20@nhahang.vn', 'tuan.kieu21@nhahang.vn', 'ngoc.au22@nhahang.vn');

-- Đủ 20 phục vụ
insert into users (kind, full_name, position, email, phone, status, work_status, hire_date, created_at)
select 'STAFF', v.full_name, 'Phục vụ', v.email, v.phone, 'ACTIVE', 'WORKING', v.hire_date::date, v.hire_date::timestamptz
from (values
    ('Dương Thị Thảo', 'thao.duong.pv1@nhahang.vn', '0928000001', '2025-11-03'),
    ('Tôn Thất Khang', 'khang.ton.pv2@nhahang.vn', '0928000002', '2026-01-15'),
    ('Lò Thị Mai', 'mai.lo.pv3@nhahang.vn', '0928000003', '2026-04-08'),
    ('Hà Văn Quyết', 'quyet.ha.pv4@nhahang.vn', '0928000004', '2026-06-21')
) as v(full_name, email, phone, hire_date);

-- Người có vai trò phải đăng nhập được: cùng mật khẩu demo
update users set password_hash = (select password_hash from users where email = 'linh.do3@nhahang.vn')
where kind = 'STAFF' and role_id is not null and password_hash is null;
