-- Phân trang theo con trỏ cho hội thoại trợ lý và voucher (mới nhất trước), cùng cách làm với V6.
create index if not exists idx_chat_sessions_created_at_id on chat_sessions (created_at, id);
create index if not exists idx_vouchers_created_at_id on vouchers (created_at, id);
-- Lịch ca đọc theo tuần (work_date between ...), không đọc cả bảng
create index if not exists idx_schedules_work_date on schedules (work_date, employee_id);
