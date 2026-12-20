/*
 * Copyright 2024 - 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package st.orm.metamodel;

import static javax.tools.Diagnostic.Kind.ERROR;

import java.io.IOException;
import java.io.Writer;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import javax.annotation.processing.*;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.*;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.FileObject;
import javax.tools.StandardLocation;

@SupportedSourceVersion(SourceVersion.RELEASE_21)
@SupportedAnnotationTypes("*")
public class TypeIndexProcessor extends AbstractProcessor {

    private Types types;
    private Elements elements;
    private Filer filer;

    private static final Set<String> INDEXED_CLASS_TYPES = Set.of(
            "st.orm.Data",
            "st.orm.Converter"
    );
    private static final Set<String> INDEXED_INTERFACE_TYPES = Set.of(
            "st.orm.repository.Repository"
    );
    /**
     * The annotation of a record outside the entity graph that the runtime constructs, such as the result row of a
     * custom query. Its index lets a native image register the record for reflection; a {@code Data} type carrying
     * the annotation is listed in the Data index only.
     */
    private static final String GENERATE_METAMODEL_TYPE = "st.orm.GenerateMetamodel";
    private static final Set<String> INDEXED_TYPES = new LinkedHashSet<>() {{
        addAll(INDEXED_CLASS_TYPES);
        addAll(INDEXED_INTERFACE_TYPES);
        add(GENERATE_METAMODEL_TYPE);
    }};

    private static final String INDEX_DIR = "META-INF/storm/";
    private final Map<String, TypeMirror> indexedTypeMirrors = new LinkedHashMap<>();
    private final Map<String, Set<String>> indexEntries = new LinkedHashMap<>();

    @Override
    public synchronized void init(ProcessingEnvironment processingEnv) {
        super.init(processingEnv);
        this.types = processingEnv.getTypeUtils();
        this.elements = processingEnv.getElementUtils();
        this.filer = processingEnv.getFiler();
        // Resolve all configured types to TypeMirrors (if present on the classpath).
        for (String typeFqName : INDEXED_TYPES) {
            TypeElement typeElement = elements.getTypeElement(typeFqName);
            if (typeElement != null) {
                indexedTypeMirrors.put(typeFqName, typeElement.asType());
            }
            // Always create an entry set, even if the type isn't present.
            indexEntries.put(typeFqName, new LinkedHashSet<>());
        }
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        if (indexedTypeMirrors.isEmpty()) {
            return false;
        }
        for (Element element : roundEnv.getRootElements()) {
            if (element instanceof TypeElement typeElement) {
                indexType(typeElement);
            }
        }
        // After all rounds, write the index files.
        if (roundEnv.processingOver()) {
            for (Map.Entry<String, Set<String>> entry : indexEntries.entrySet()) {
                String typeFqName = entry.getKey();
                Set<String> types = entry.getValue();
                writeIndex(typeFqName, types);
            }
        }
        return false; // Do not claim any annotations.
    }

    /**
     * Indexes the type and the types nested in it, at any depth, by binary name ({@code Outer$Inner}). A private type,
     * or one nested in a private type, is left out, as the metamodel processor leaves it out.
     */
    private void indexType(TypeElement typeElement) {
        if (typeElement.getModifiers().contains(Modifier.PRIVATE)) {
            return;
        }
        String fqcn = elements.getBinaryName(typeElement).toString();
        boolean indexedAsData = false;
        for (Map.Entry<String, TypeMirror> entry : indexedTypeMirrors.entrySet()) {
            String typeFqName = entry.getKey();
            TypeMirror targetType = entry.getValue();
            if (typeFqName.equals(GENERATE_METAMODEL_TYPE)) {
                continue;
            }
            // The repository index lists repository interfaces, which the runtime creates and scans; a class that
            // implements one, such as Storm's own implementation, is no repository to create.
            if (INDEXED_INTERFACE_TYPES.contains(typeFqName) && typeElement.getKind() != ElementKind.INTERFACE) {
                continue;
            }
            // A sealed Data interface is a type of its own: a sealed entity, or the target of a polymorphic
            // foreign key, which the runtime and the native-image feature find through the index.
            boolean allowInterfaces = INDEXED_INTERFACE_TYPES.contains(typeFqName)
                    || (typeFqName.equals("st.orm.Data") && typeElement.getModifiers().contains(Modifier.SEALED));
            if (isSubtypeOf(typeElement, targetType, allowInterfaces)) {
                indexEntries.get(typeFqName).add(fqcn);
                indexedAsData |= typeFqName.equals("st.orm.Data");
            }
        }
        if (!indexedAsData && isAnnotatedRecord(typeElement, indexedTypeMirrors.get(GENERATE_METAMODEL_TYPE))) {
            indexEntries.get(GENERATE_METAMODEL_TYPE).add(fqcn);
        }
        for (Element enclosed : typeElement.getEnclosedElements()) {
            if (enclosed instanceof TypeElement nested) {
                indexType(nested);
            }
        }
    }

    private boolean isAnnotatedRecord(TypeElement type, TypeMirror annotationType) {
        if (annotationType == null) {
            return false;
        }
        ElementKind kind = type.getKind();
        if (kind != ElementKind.CLASS && kind != ElementKind.RECORD) {
            return false;
        }
        return type.getAnnotationMirrors().stream()
                .anyMatch(mirror -> types.isSameType(mirror.getAnnotationType(), annotationType));
    }

    private boolean isSubtypeOf(TypeElement type, TypeMirror target, boolean allowInterfaces) {
        ElementKind kind = type.getKind();
        if (kind == ElementKind.CLASS || kind == ElementKind.RECORD) {
            // Classes and records are always allowed; Java entities and projections are records.
        } else if (kind == ElementKind.INTERFACE && allowInterfaces) {
            // Interfaces are allowed only for certain indexed types (e.g., Repository).
        } else {
            return false;
        }
        TypeMirror a = types.erasure(type.asType());
        TypeMirror b = types.erasure(target);
        if (types.isSameType(a, b)) {
            return false;
        }
        return types.isSubtype(a, b);
    }

    private void writeIndex(String typeFqName, Set<String> types) {
        if (types.isEmpty()) {
            return;
        }
        String resourceName = INDEX_DIR + typeFqName + ".idx";
        try {
            FileObject file = filer.createResource(
                    StandardLocation.CLASS_OUTPUT,
                    "",
                    resourceName
            );
            try (Writer writer = file.openWriter()) {
                for (String fqcn : types) {
                    writer.write(fqcn);
                    writer.write('\n');
                }
            }
        } catch (IOException e) {
            processingEnv.getMessager().printMessage(
                    ERROR,
                    "Failed to write index for " + typeFqName + ". Error: " + e
            );
        }
    }
}
