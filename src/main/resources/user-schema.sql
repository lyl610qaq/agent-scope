create table if not exists app_user (
    id uuid primary key,
    username varchar(64) not null,
    phone varchar(20) not null,
    password_hash varchar(255) not null,
    nickname varchar(64),
    status varchar(16) not null default 'ACTIVE'
        check (status in ('ACTIVE', 'DISABLED')),
    created_at timestamptz not null,
    updated_at timestamptz not null,
    constraint app_user_username_uk unique (username),
    constraint app_user_phone_uk unique (phone)
);
