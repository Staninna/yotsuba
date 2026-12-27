package dev.stan.yotsuba.data.net.dto

import kotlinx.serialization.Serializable

@Serializable
data class CatalogPageDto(
    val page: Int,
    val threads: List<PostDto> = emptyList(),
)
