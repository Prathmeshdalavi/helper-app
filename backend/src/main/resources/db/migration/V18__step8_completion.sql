-- Which coupons the Customer App may advertise. Existing coupons stay private: nothing is
-- shown until an administrator says so.
ALTER TABLE coupons ADD COLUMN advertised boolean NOT NULL DEFAULT false;
