package dev.stan.yotsuba.data.net.dto

import kotlinx.serialization.Serializable

@Serializable
data class ThreadDto(
    val posts: List<PostDto> = emptyList(),
)
