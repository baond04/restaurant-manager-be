-- Thời điểm nhân viên phục vụ xác nhận đã nhận/giao món đã ra từ bếp (ẩn khỏi danh sách theo dõi gọi món, vẫn giữ trên hóa đơn).
alter table order_items add column confirmed_at timestamptz;

