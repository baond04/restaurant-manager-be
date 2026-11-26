-- Dữ liệu GIẢ chỉ để demo (chạy sau V4). Ba việc:
-- 1) Bếp và phục vụ đăng nhập được (vai trò KITCHEN, STAFF).
-- 2) Mọi món đều có công thức để trừ kho (trước chỉ 9/36 món có).
-- 3) Mật khẩu demo đủ mạnh theo chính sách mới: Nhahang@2026 (thay 123456).

update users set role_id = (select id from roles where code = 'KITCHEN') where kind = 'STAFF' and position in ('Bếp trưởng', 'Bếp chính', 'Phụ bếp');
update users set role_id = (select id from roles where code = 'STAFF') where kind = 'STAFF' and role_id is null and position = 'Phục vụ' and work_status <> 'QUIT';
update users set password_hash = '$2b$11$68pFuoUNYUjhnv5ypUdu5ufn2LqtAzhDX697SJCCHv5kscrgsxV5m' where kind = 'CUSTOMER' or role_id is not null;

insert into ingredients (name, unit, stock, min_stock, cost) values
('Mực', 'kg', 6, 3, 260000),
('Cá basa', 'kg', 10, 4, 90000),
('Nghêu', 'kg', 8, 3, 50000),
('Trứng gà', 'quả', 120, 40, 3500),
('Bánh tráng', 'xấp', 30, 10, 15000),
('Bột chiên', 'kg', 10, 3, 30000),
('Mì Quảng', 'kg', 8, 3, 35000),
('Cải thìa', 'kg', 6, 3, 25000),
('Cà chua', 'kg', 10, 4, 25000),
('Trà', 'kg', 2, 1, 200000),
('Chanh', 'kg', 5, 2, 30000),
('Đường', 'kg', 20, 5, 22000),
('Đậu xanh', 'kg', 5, 2, 45000),
('Đậu đỏ', 'kg', 5, 2, 50000),
('Nếp cẩm', 'kg', 5, 2, 55000),
('Sữa chua', 'hộp', 60, 20, 8000),
('Gạo', 'kg', 50, 20, 20000),
('Ngó sen', 'kg', 4, 2, 80000),
('Mật ong', 'lít', 3, 1, 200000),
('Rau củ', 'kg', 15, 5, 25000),
('Sả', 'kg', 3, 1, 30000);

insert into item_recipe (item_id, ingredient_id, qty)
select v.item, i.id, v.qty
from (values
          (2, 'Thịt heo', 0.08), (2, 'Bánh tráng', 0.2),
          (3, 'Tôm', 0.05), (3, 'Thịt heo', 0.05), (3, 'Bột chiên', 0.1), (3, 'Rau sống', 0.05),
          (4, 'Gà', 0.2), (4, 'Bột chiên', 0.05),
          (5, 'Ngó sen', 0.15), (5, 'Tôm', 0.05), (5, 'Đậu phộng', 0.02),
          (9, 'Mì Quảng', 0.15), (9, 'Tôm', 0.04), (9, 'Thịt heo', 0.05), (9, 'Bánh tráng', 0.05),
          (10, 'Gà', 0.12), (10, 'Bánh phở', 0.2),
          (11, 'Cua đồng', 0.1), (11, 'Bún tươi', 0.2), (11, 'Cà chua', 0.05), (11, 'Đậu hũ', 1),
          (13, 'Gạo', 0.2), (13, 'Tôm', 0.05), (13, 'Mực', 0.05), (13, 'Trứng gà', 1),
          (14, 'Gạo', 0.2), (14, 'Gà', 0.15),
          (16, 'Cá basa', 0.35), (16, 'Nước mắm', 0.03),
          (17, 'Gà', 0.6), (17, 'Mật ong', 0.03),
          (18, 'Tôm', 0.3),
          (19, 'Thịt heo', 0.35),
          (20, 'Đậu hũ', 3), (20, 'Cà chua', 0.1),
          (22, 'Cải thìa', 0.25), (22, 'Nấm', 0.08),
          (23, 'Rau củ', 0.3), (23, 'Nước mắm', 0.02),
          (24, 'Tôm', 0.25), (24, 'Mực', 0.2), (24, 'Nghêu', 0.3), (24, 'Sả', 0.05), (24, 'Bún tươi', 0.4),
          (25, 'Thịt bò', 0.4), (25, 'Rau sống', 0.2), (25, 'Bánh tráng', 0.3),
          (26, 'Nấm', 0.6), (26, 'Đậu hũ', 3), (26, 'Rau củ', 0.3),
          (28, 'Trà', 0.005),
          (30, 'Trà', 0.005), (30, 'Chanh', 0.03), (30, 'Đường', 0.02),
          (31, 'Bơ', 0.15), (31, 'Sữa đặc', 0.1),
          (33, 'Đậu đỏ', 0.03), (33, 'Đậu xanh', 0.03), (33, 'Dừa', 0.2),
          (34, 'Trứng gà', 1), (34, 'Sữa đặc', 0.1), (34, 'Đường', 0.02),
          (35, 'Dừa', 0.5),
          (36, 'Sữa chua', 1), (36, 'Nếp cẩm', 0.03),
          (6, 'Rau sống', 0.05), (8, 'Sả', 0.02), (12, 'Trứng gà', 1), (15, 'Rau sống', 0.05), (21, 'Nước mắm', 0.01),
          (29, 'Chanh', 0.01)
     ) v(item, name, qty)
         join ingredients i on i.name = v.name
where exists (select 1 from items where id = v.item);
