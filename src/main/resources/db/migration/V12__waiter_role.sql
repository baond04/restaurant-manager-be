-- Vai trò Phục vụ: xem lịch làm của mình, sơ đồ bàn, xác nhận khách vào bàn, mở bàn, gọi món hộ khách, xử lý yêu cầu của khách.
-- Không thu tiền, không hủy món, không sửa thực đơn, kho, báo cáo.
insert into roles (code, name, description, is_system)
values ('WAITER', 'Phục vụ', 'Sơ đồ bàn, xác nhận khách vào bàn, mở bàn, gọi món hộ khách, yêu cầu của khách, lịch làm của mình.', true)
on conflict (code) do nothing;
insert into role_permissions (role_id, permission)
select r.id, p.perm from roles r cross join (values
    ('schedule:view_own'), ('table:view'), ('table:operate'), ('order:view'), ('order:create'), ('menu:view'), ('request:handle')
) p(perm)
where r.code = 'WAITER'
on conflict do nothing;

-- Bếp nấu xong là món ra bàn luôn (phục vụ đứng chờ mang ra, không bấm trên hệ thống): bỏ bước "Sẵn sàng, chờ mang ra"
update order_items set status = 'SERVED' where status = 'READY';
