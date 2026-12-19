/**
 * Immutable frame snapshot passed from simulation to any renderer adapter.
 */
data class RenderSnapshot(
    val frameId: Long,
    val simTimeSeconds: Double,
    val alpha: Float,
    val camera: CameraSnapshot,
    val commands: List<RenderCommand>
) {
    companion object {
        // Primitive comparisons avoid boxing overhead in TimSort hot paths.
        private val ORDER: Comparator<RenderCommand> = Comparator { a, b ->
            val layerCmp = a.layer.compareTo(b.layer)
            if (layerCmp != 0) return@Comparator layerCmp
            val yCmp = a.sortY.compareTo(b.sortY)
            if (yCmp != 0) return@Comparator yCmp
            a.tieBreaker.compareTo(b.tieBreaker)
        }

        private fun isAlreadySorted(list: List<RenderCommand>): Boolean {
            for (i in 1 until list.size) {
                if (ORDER.compare(list[i - 1], list[i]) > 0) return false
            }
            return true
        }

        internal fun sortedOwned(
            frameId: Long,
            simTimeSeconds: Double,
            alpha: Float,
            camera: CameraSnapshot,
            ownedList: MutableList<RenderCommand>
        ): RenderSnapshot {
            if (ownedList.size > 1 && !isAlreadySorted(ownedList)) {
                ownedList.sortWith(ORDER)
            }
            return RenderSnapshot(
                frameId = frameId,
                simTimeSeconds = simTimeSeconds,
                alpha = alpha,
                camera = camera,
                commands = Collections.unmodifiableList(ownedList)
            )
        }

        fun sorted(
            frameId: Long,
            simTimeSeconds: Double,
            alpha: Float,
            camera: CameraSnapshot,
            commands: List<RenderCommand>
        ): RenderSnapshot {
            if (commands.isEmpty()) {
                return RenderSnapshot(frameId, simTimeSeconds, alpha, camera, emptyList())
            }
            return sortedOwned(frameId, simTimeSeconds, alpha, camera, ArrayList(commands))
        }
    }
}

class RenderSnapshotBuilder {
    private var commands = ArrayList<RenderCommand>(64)

    fun clear() {
        commands.clear()
    }

    fun add(command: RenderCommand) {
        commands.add(command)
    }

    fun build(
        frameId: Long,
        simTimeSeconds: Double,
        alpha: Float,
        camera: CameraSnapshot = CameraSnapshot(),
        sort: Boolean = true
    ): RenderSnapshot {
        if (commands.isEmpty()) {
            return RenderSnapshot(frameId, simTimeSeconds, alpha, camera, emptyList())
        }
        val out = commands
        commands = ArrayList(out.size.coerceAtLeast(16))
        return if (sort) {
            RenderSnapshot.sortedOwned(frameId, simTimeSeconds, alpha, camera, out)
        } else {
            RenderSnapshot(
                frameId = frameId,
                simTimeSeconds = simTimeSeconds,
                alpha = alpha,
                camera = camera,
                commands = Collections.unmodifiableList(out)
            )
        }
    }
}