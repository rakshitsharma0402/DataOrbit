package io.github.rakshitsharma0402.dataorbit.formats.application;

import io.github.rakshitsharma0402.dataorbit.formats.api.DataFormatProvider;
import io.github.rakshitsharma0402.dataorbit.formats.api.DataFormats;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** The registered providers; format IDs and file extensions must be unique. */
public final class DefaultDataFormats implements DataFormats {

    private final List<DataFormatProvider> providers;
    private final Map<String, DataFormatProvider> byId = new HashMap<>();
    private final Map<String, DataFormatProvider> byExtension = new HashMap<>();

    public DefaultDataFormats(List<DataFormatProvider> providers) {
        this.providers = providers.stream().sorted(Comparator.comparing(DataFormatProvider::formatId)).toList();
        for (DataFormatProvider provider : this.providers) {
            if (byId.put(provider.formatId(), provider) != null) {
                throw new IllegalArgumentException("two providers for format " + provider.formatId());
            }
            for (String extension : provider.fileExtensions()) {
                if (byExtension.put(extension, provider) != null) {
                    throw new IllegalArgumentException("two providers for extension " + extension);
                }
            }
        }
    }

    @Override
    public List<DataFormatProvider> all() {
        return providers;
    }

    @Override
    public Optional<DataFormatProvider> find(String formatId) {
        return Optional.ofNullable(byId.get(formatId));
    }

    @Override
    public Optional<DataFormatProvider> forFileName(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return Optional.empty();
        }
        return Optional.ofNullable(byExtension.get(fileName.substring(dot + 1).toLowerCase(Locale.ROOT)));
    }
}
