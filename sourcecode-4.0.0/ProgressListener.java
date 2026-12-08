/**
 * Callback di avanzamento usato da LibraryManager (e, quando lo collegheremo,
 * da AssetManager). Puo' essere chiamato da un thread qualsiasi: chi lo
 * implementa deve ricordarsi di passare all'EDT prima di toccare Swing
 * (SegmentedProgressBar lo fa gia' da solo).
 */
public interface ProgressListener {
    /**
     * @param done  elementi completati finora
     * @param total elementi totali (0 = niente da fare in questa fase)
     * @param label descrizione dell'ultimo elemento elaborato (puo' essere vuota)
     */
    void onProgress(int done, int total, String label);
}
