# this dockerfile is very closely based off the one in the ktor docs
FROM --platform=$BUILDPLATFORM gradle:latest AS cache
RUN mkdir -p /home/gradle/cache_home
ENV GRADLE_USER_HOME=/home/gradle/cache_home
COPY build.gradle.* gradle.properties /home/gradle/app/
COPY gradle /home/gradle/app/gradle
WORKDIR /home/gradle/app
RUN gradle dependencies

# now that we're in Docker, we can't use a testcontainer for codegen
# instead, we'll run the database manually and have codegen work off that
FROM --platform=$BUILDPLATFORM gradle:latest AS codegen
RUN apt-get update && apt-get install -y --no-install-recommends \
    postgresql postgresql-contrib

COPY --from=cache /home/gradle/cache_home /home/gradle/.gradle
COPY build.gradle.* gradle.properties /home/gradle/gen/
COPY gradle /home/gradle/gen/gradle
COPY src/main/resources/db/migration/ /home/gradle/gen/src/main/resources/db/migration/

WORKDIR /home/gradle/gen

RUN service postgresql start \
   && su postgres -c "psql -c \"CREATE ROLE lychee LOGIN SUPERUSER PASSWORD 'lychee'\"" \
   && su postgres -c "createdb -O lychee lychee" \
   && LYCHEE_CODEGEN_LOCAL_DB=1 gradle jooqCodegen

FROM --platform=$BUILDPLATFORM gradle:latest AS build
COPY --from=cache /home/gradle/cache_home /home/gradle/.gradle
COPY --chown=gradle:gradle . /home/gradle/src
COPY --from=codegen /home/gradle/gen/build/generated/sources/jooq /home/gradle/src/build/generated/sources/jooq
WORKDIR /home/gradle/src
RUN gradle buildFatJar --no-daemon

FROM amazoncorretto:26-alpine AS runtime
EXPOSE 8080
RUN mkdir /app
COPY --from=build /home/gradle/src/build/libs/*.jar /app/lychee.jar

HEALTHCHECK --interval=30s --timeout=3s --start-period=10s --retries=3 \
  CMD wget --no-verbose --tries=1 --spider http://0.0.0.0:8080/health || exit 1

VOLUME ["/data/"]

ENTRYPOINT ["java", "-jar", "/app/lychee.jar"]

LABEL org.opencontainers.image.source=https://codeberg.org/qimiko/lychee
LABEL org.opencontainers.image.description="1.9 GDPS backend server"
LABEL org.opencontainers.image.licenses=Apache-2.0
