# lychee

A 1.9-focused GD private server, with some 2.2 compatibility.

See the [TODO](TODO.md) for what remains unfinished.

## Building & Running

To build or run the project, use one of the following tasks:

| Task                          | Description                                                          |
|-------------------------------|----------------------------------------------------------------------|
| `./gradlew test`              | Run the tests                                                        |
| `./gradlew build`             | Build everything                                                     |
| `buildFatJar`                 | Build an executable JAR of the server with all dependencies included |
| `buildImage`                  | Build the docker image to use with the fat JAR                       |
| `publishImageToLocalRegistry` | Publish the docker image locally                                     |
| `run`                         | Run the server                                                       |
| `runDocker`                   | Run using the local docker image                                     |
| `jooqCodegen`                 | Performs codegen after a database update                             |

Codegen requires Docker to be installed :(

You'll also want to set the following environment variables:

| Name            | Description                          |
|-----------------|--------------------------------------|
| DB_URL          | JDBC url for the PostgreSQL database |
| DB_USER         | Database user                        |
| DB_PASS         | Database password                    |
| ENDPOINT_TOKEN  | Token for [cron jobs](#cron-jobs)    |

Or, you can provide a custom application config through passing the `config` parameter: `-config=application.yaml`.

## Cron Jobs

If `cron.internal_schedule` is true in the configuration, the server will schedule each task once a day. Otherwise, use the token specified in `cron.endpoint_token` to manually perform tasks (like if you're using a serverless setup or want more control over execution). An admin account token can also be used in place of the cron token. 

Current cron jobs:

| Route                        | Description                              |
|------------------------------|------------------------------------------|
| `/v2/cron/delete-old-levels` | Deletes data for levels over 30 days old |

## Server Migration

Lychee supports server migration from legacy [GMDPrivateServer](https://github.com/Cvolton/GMDprivateServer) instances! This is a somewhat manual process, but here is the rough overview of the steps:

1. Run Lychee once with a clean database to generate the initial schema 
2. Run the migration script. This script can be found in [/scripts/migrate/migrate.py](/scripts/migrate/migrate.py). The first argument is the database URL for the Lychee PostgreSQL server (no JDBC) and the second argument is the URL for the MySQL server (takes the same format as PSQL URL but uses the `mysql` protocol).
3. Copy the data folder from GMDPrivateServer to the data folder in Lychee. Note that the account saves folder has been renamed from `accounts` to `saves`.  
4. Start Lychee. The data should be migrated now :)

Note: Not everything from GMDPrivateServer will be migrated over. Namely, most 2.0+ features are not stored within the database. You should keep a backup of the old database.


