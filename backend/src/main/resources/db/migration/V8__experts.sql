-- Expert (worker app) profile, onboarding, KYC and customer favourites.

CREATE SEQUENCE expert_code_seq START 100001;

CREATE TABLE experts (
    user_id       uuid        PRIMARY KEY REFERENCES users (id),
    code          varchar(12) NOT NULL UNIQUE,
    area          varchar(80),
    language      varchar(20) NOT NULL DEFAULT 'English',
    status        varchar(12) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'SUSPENDED')),
    online        boolean     NOT NULL DEFAULT false,
    latitude      double precision CHECK (latitude IS NULL OR latitude BETWEEN -90 AND 90),
    longitude     double precision CHECK (longitude IS NULL OR longitude BETWEEN -180 AND 180),
    location_at   timestamptz,
    profile_completed_at timestamptz,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_experts_online ON experts (online) WHERE online;

CREATE TABLE expert_skills (
    expert_id uuid        NOT NULL REFERENCES experts (user_id) ON DELETE CASCADE,
    skill     varchar(20) NOT NULL CHECK (skill IN
        ('mopping', 'dusting', 'dishes', 'chopping', 'surfaces', 'bathroom', 'laundry', 'fridge', 'tidying')),
    PRIMARY KEY (expert_id, skill)
);

CREATE TABLE kyc_documents (
    expert_id        uuid        NOT NULL REFERENCES experts (user_id) ON DELETE CASCADE,
    doc_type         varchar(10) NOT NULL CHECK (doc_type IN ('aadhaar', 'pan', 'photo', 'police')),
    status           varchar(10) NOT NULL CHECK (status IN ('inReview', 'verified', 'rejected')),
    file_id          uuid        NOT NULL REFERENCES stored_files (id),
    rejection_reason varchar(200),
    reviewed_by      uuid        REFERENCES users (id),
    reviewed_at      timestamptz,
    updated_at       timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (expert_id, doc_type)
);
CREATE INDEX ix_kyc_review ON kyc_documents (updated_at) WHERE status = 'inReview';

CREATE TABLE favourite_experts (
    customer_id uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    expert_id   uuid        NOT NULL REFERENCES experts (user_id) ON DELETE CASCADE,
    created_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (customer_id, expert_id)
);
