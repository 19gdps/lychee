# lychee

A 1.9-focused GD private server, with some 2.2 compatibility.

See the [TODO](TODO.md) for what remains unfinished.

## Building & Running

To build or run the project, use one of the following tasks:

| Task                          | Description                                                          |
| ------------------------------|--------------------------------------------------------------------- |
| `./gradlew test`              | Run the tests                                                        |
| `./gradlew build`             | Build everything                                                     |
| `buildFatJar`                 | Build an executable JAR of the server with all dependencies included |
| `buildImage`                  | Build the docker image to use with the fat JAR                       |
| `publishImageToLocalRegistry` | Publish the docker image locally                                     |
| `run`                         | Run the server                                                       |
| `runDocker`                   | Run using the local docker image                                     |
| `jooqCodegen`                 | Performs codegen after a database update                             |

Codegen requires Docker to be installed :(
