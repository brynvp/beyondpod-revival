package com.wittrplayer.app.domain.usecase.category

import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.repository.CategoryRepository
import javax.inject.Inject

class CreateCategoryUseCase @Inject constructor(
    private val categoryRepository: CategoryRepository
) {
    suspend operator fun invoke(category: CategoryEntity): Long =
        categoryRepository.createCategory(category)
}
