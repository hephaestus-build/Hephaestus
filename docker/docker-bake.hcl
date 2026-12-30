# The Dockerfile images that `.github/workflows/ci-images.yml` builds for one platform
# in one job. The workflow sets the variables below from the environment and the platform with
# `--set *.platform=…`. The labels are written here and not by docker/metadata-action, which needs the
# GitHub API to learn the repository and the commit, so the build would fail with that API.

variable "REGISTRY" {
  default = "ghcr.io"
}

# The platform as a tag-safe pair, such as linux-amd64: each platform keeps its own build cache.
variable "PLATFORM_PAIR" {
  default = "linux-amd64"
}

# "true" pushes each image by digest only; the manifest job publishes tags after verification.
variable "PUBLISH" {
  default = "false"
}

# "true" only where the build cache may be written: merge groups and the default branch.
variable "WRITE_CACHE" {
  default = "false"
}

# The commit that names the images. The workflow gives the head commit of a pull request, although it
# builds that image from the merge commit, because no other run can name the merge commit.
variable "COMMIT" {
  default = ""
}

function "repository" {
  params = [name]
  result = "${REGISTRY}/hephaestus-build/${name}"
}

target "image" {
  # A refreshed package stage does not invalidate cached descendants in BuildKit.
  no-cache-filter = ["os-packages", "runtime"]
  # Each image adds its own title and description.
  labels = {
    "org.opencontainers.image.url" = "https://github.com/hephaestus-build/Hephaestus"
    "org.opencontainers.image.source" = "https://github.com/hephaestus-build/Hephaestus"
    "org.opencontainers.image.version" = COMMIT
    "org.opencontainers.image.revision" = COMMIT
    "org.opencontainers.image.created" = timestamp()
    "org.opencontainers.image.vendor" = "AET TUM"
    "org.opencontainers.image.licenses" = "MIT"
  }
}

target "runtime" {
  inherits   = ["image"]
  labels = {
    "org.opencontainers.image.title" = "Hephaestus Runtime"
    "org.opencontainers.image.description" = "Private workflow engine and executor"
    "hephaestus.component" = "runtime"
  }
  context    = "."
  dockerfile = "runtime/Dockerfile"
  cache-from = ["type=registry,ref=${repository("runtime")}:cache-main-${PLATFORM_PAIR}"]
  cache-to   = WRITE_CACHE == "true" ? ["type=registry,ref=${repository("runtime")}:cache-main-${PLATFORM_PAIR},mode=max"] : []
  output     = PUBLISH == "true" ? ["type=image,\"name=${repository("runtime")}\",push-by-digest=true,name-canonical=true,push=true"] : ["type=cacheonly"]
}

target "postgres" {
  inherits   = ["image"]
  labels = {
    "org.opencontainers.image.title" = "Hephaestus Postgres"
    "org.opencontainers.image.description" = "PostgreSQL + pg_partman for all environments (dev, staging and production)"
    "hephaestus.component" = "postgres"
  }
  context    = "docker/postgres"
  dockerfile = "Dockerfile"
  cache-from = ["type=registry,ref=${repository("postgres")}:cache-main-${PLATFORM_PAIR}"]
  cache-to   = WRITE_CACHE == "true" ? ["type=registry,ref=${repository("postgres")}:cache-main-${PLATFORM_PAIR},mode=max"] : []
  output     = PUBLISH == "true" ? ["type=image,\"name=${repository("postgres")}\",push-by-digest=true,name-canonical=true,push=true"] : ["type=cacheonly"]
}
