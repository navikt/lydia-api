-- ${flyway:timestamp}

DO $$
    BEGIN
        IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'cloudsqliamuser') THEN
            CREATE ROLE cloudsqliamuser WITH NOLOGIN;
        END IF;
    EXCEPTION WHEN DUPLICATE_OBJECT THEN
        RAISE NOTICE 'not creating role cloudsqliamuser -- it already exists';
    END
$$;

DO $$
    BEGIN
        IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'cloudsqliamuser') THEN
            grant all on all tables in schema public to cloudsqliamuser;
            grant all on all sequences in schema public to cloudsqliamuser;
        ELSE
            RAISE NOTICE 'not granting privileges -- role cloudsqliamuser does not exist';
        END IF;
    EXCEPTION WHEN OTHERS THEN
        RAISE NOTICE 'could not grant privileges to cloudsqliamuser (SQLSTATE %)', SQLSTATE;
    END
$$;