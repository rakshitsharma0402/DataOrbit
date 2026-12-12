package io.github.rakshitsharma0402.dataorbit.formats.api;

import java.util.List;
import java.util.Optional;

/** The registered format providers. */
public interface DataFormats {

    /** All providers, ordered by format ID. */
    List<DataFormatProvider> all();

    /** The provider of a format ID. */
    Optional<DataFormatProvider> find(String formatId);

    /** The provider whose extension matches a file name, case-insensitively. */
    Optional<DataFormatProvider> forFileName(String fileName);
}
