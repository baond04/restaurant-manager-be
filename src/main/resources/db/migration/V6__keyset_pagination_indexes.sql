-- Index cho phân trang theo con trỏ (keyset): cột lọc bằng "=" đứng trước, rồi cột sắp xếp, cuối cùng là id (phá hòa khi trùng thời điểm).
-- Truy vấn: where [lọc] and (sort_col, id) < (:giá trị, :id) order by sort_col desc, id desc limit n + 1
-- Có index đúng thứ tự thì PostgreSQL nhảy thẳng tới con trỏ và đọc n + 1 dòng: trang 1 hay trang 1000 tốn như nhau.
-- B-tree đọc được cả hai chiều nên (time, id) phục vụ cả sắp tăng lẫn giảm.

-- Hóa đơn: lịch sử hóa đơn (mới nhất trước), lọc thêm theo thu ngân
drop index if exists idx_bills_paid_at;
create index idx_bills_paid_at_id on bills (paid_at, id);
create index idx_bills_cashier_paid_at on bills (cashier_id, paid_at, id);

-- Đơn: danh sách đơn, lịch sử ăn của từng khách
create index idx_orders_opened_at_id on orders (opened_at, id);
create index idx_orders_customer_opened_at on orders (customer_id, opened_at, id);

-- Món đang làm (màn hình bếp, số đếm trên menu): chỉ đánh index phần nhỏ chưa mang ra
create index idx_order_items_active on order_items (status) where status in ('PENDING', 'COOKING', 'READY');

-- Đặt bàn: theo giờ đến, và theo khách
drop index if exists idx_reservations_time;
create index idx_reservations_time_id on reservations (time, id);
create index idx_reservations_customer_time on reservations (customer_id, time, id);

-- Đánh giá: trang kiểm duyệt (mới nhất trước), và đánh giá của một món
create index idx_reviews_created_at_id on reviews (created_at, id);
create index idx_reviews_item_created_at on reviews (item_id, created_at, id);

-- Phiếu kho: mới nhất trước, lọc theo nguyên liệu
create index idx_inventory_tx_created_at_id on inventory_transactions (created_at, id);
create index idx_inventory_tx_ingredient_created_at on inventory_transactions (ingredient_id, created_at, id);

-- Khách hàng: mới đăng ký trước (users chứa cả nhân viên nên lọc kind trước)
create index idx_users_kind_created_at on users (kind, created_at, id);
