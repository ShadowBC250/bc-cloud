package com.drdisagree.teledrive.domain.usecase

import com.drdisagree.teledrive.core.common.AppResult
import com.drdisagree.teledrive.core.files.LocalCleanup
import com.drdisagree.teledrive.domain.model.FreeUpSpace
import com.drdisagree.teledrive.domain.repository.FileRepository
import com.drdisagree.teledrive.domain.repository.TransferRepository

/**
 * "Free up space (cloud only)": drops the copies kept on this computer, for files and for whole
 * folders. The cloud copy is never touched, and nothing happens at all while any of the files is
 * still being uploaded.
 */
class FreeUpSpaceUseCase(
    private val fileRepository: FileRepository,
    private val transferRepository: TransferRepository
) {

    sealed interface Result {
        /** [count] files have not finished uploading; nothing was changed. */
        data class Blocked(val count: Int) : Result

        /** Everything chosen is already only in the cloud. */
        data object NothingToFree : Result

        data class Done(val cleanup: AppResult<LocalCleanup>) : Result
    }

    suspend operator fun invoke(fileIds: List<String>, folderIds: List<String>): Result {
        val ids = (fileIds + folderIds.flatMap { fileRepository.fileIdsInTree(it) }).distinct()
        val plan = FreeUpSpace.plan(fileRepository.filesByIds(ids))
        if (plan.blocked > 0) return Result.Blocked(plan.blocked)
        if (plan.ids.isEmpty()) return Result.NothingToFree

        // No longer "kept": otherwise the copies would be skipped, or fetched again.
        fileRepository.setFilesAvailableOffline(plan.ids, false)
        folderIds.forEach { fileRepository.setFolderAvailableOffline(it, false) }
        transferRepository.cancelForFiles(plan.ids)
        return Result.Done(fileRepository.deleteLocalCopy(plan.ids))
    }
}
