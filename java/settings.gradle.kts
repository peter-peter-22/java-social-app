rootProject.name = "java"

include(
    // common
    ":cockroach-db",
    ":observability",

    // media service
    ":object-storage",
    ":media-contract",
    ":media-json",
    ":media-worker-core",
    ":media-worker-spring",
    ":media-registry",
    ":media-api",
    ":media-client",
    ":image-worker",
    ":video-worker",

    // social service
    ":social-contract",
    ":social-registry",
    ":social-api",
    ":social-client"
)

// common
project(":cockroach-db").projectDir = file("modules/common/cockroach-db")
project(":observability").projectDir = file("modules/common/observability")

// media service
project(":object-storage").projectDir = file("modules/media/object-storage")
project(":media-contract").projectDir = file("modules/media/media-contract")
project(":media-json").projectDir = file("modules/media/media-json")
project(":media-worker-core").projectDir = file("modules/media/media-worker-core")
project(":media-worker-spring").projectDir = file("modules/media/media-worker-spring")
project(":media-registry").projectDir = file("modules/media/media-registry")
project(":media-api").projectDir = file("modules/media/media-api")
project(":media-client").projectDir = file("modules/media/media-client")
project(":image-worker").projectDir = file("modules/media/image-worker")
project(":video-worker").projectDir = file("modules/media/video-worker")

// social service
project(":social-contract").projectDir = file("modules/social/social-contract")
project(":social-registry").projectDir = file("modules/social/social-registry")
project(":social-api").projectDir = file("modules/social/social-api")
project(":social-client").projectDir = file("modules/social/social-client")