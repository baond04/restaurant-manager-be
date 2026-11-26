-- 20 phục vụ demo có tài khoản vai trò Phục vụ, cùng mật khẩu demo
update users set role_id = (select id from roles where code = 'WAITER'),
    password_hash = (select password_hash from users where email = 'linh.do3@nhahang.vn')
where kind = 'STAFF' and position = 'Phục vụ';
