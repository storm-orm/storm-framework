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
package st.orm.jackson.spi;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.DeserializationConfig;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.KeyDeserializer;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.deser.Deserializers;
import tools.jackson.databind.deser.ValueInstantiator;
import tools.jackson.databind.deser.ValueInstantiators;
import tools.jackson.databind.deser.jdk.MapDeserializer;
import tools.jackson.databind.jsontype.TypeDeserializer;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.type.MapType;

/**
 * Lets a set and a map with enum keys keep the order of the JSON, as a list and any other map do. Jackson creates a
 * {@link HashSet} for the one and an {@code EnumMap} for the other.
 *
 * <p>Only the collection that Jackson creates by itself is another one: a deserializer for the type, of the field or of
 * a module of the application, is used as it is. The module is added before those, as Jackson asks the one that was
 * added last first.</p>
 *
 * @since 1.18
 */
final class JsonOrderModule extends SimpleModule {

    JsonOrderModule() {
        super("StormJsonOrder");
    }

    @Override
    public void setupModule(SetupContext context) {
        super.setupModule(context);
        context.addValueInstantiators(new SetInstantiators());
        context.addDeserializers(new EnumKeyMaps());
    }

    private static final class SetInstantiators extends ValueInstantiators.Base {

        @Override
        public ValueInstantiator modifyValueInstantiator(DeserializationConfig config,
                                                         BeanDescription.Supplier beanDescription,
                                                         ValueInstantiator defaultInstantiator) {
            return beanDescription.getBeanClass() == HashSet.class
                    ? new CollectionInstantiator(LinkedHashSet.class, LinkedHashSet::new)
                    : defaultInstantiator;
        }
    }

    private static final class EnumKeyMaps extends Deserializers.Base {

        @Override
        public boolean hasDeserializerFor(DeserializationConfig config, Class<?> valueType) {
            return false;
        }

        @Override
        @SuppressWarnings("unchecked")
        public @Nullable ValueDeserializer<?> findMapDeserializer(MapType type,
                                                                  DeserializationConfig config,
                                                                  BeanDescription.Supplier beanDescription,
                                                                  @Nullable KeyDeserializer keyDeserializer,
                                                                  @Nullable TypeDeserializer elementTypeDeserializer,
                                                                  @Nullable ValueDeserializer<?> elementDeserializer) {
            return type.getRawClass() == Map.class && type.getKeyType().isEnumType()
                    ? new MapDeserializer(type, new CollectionInstantiator(LinkedHashMap.class, LinkedHashMap::new),
                            keyDeserializer, (ValueDeserializer<Object>) elementDeserializer, elementTypeDeserializer)
                    : null;
        }
    }

    private static final class CollectionInstantiator extends ValueInstantiator.Base {
        private final Supplier<?> constructor;

        CollectionInstantiator(Class<?> type, Supplier<?> constructor) {
            super(type);
            this.constructor = constructor;
        }

        @Override
        public boolean canCreateUsingDefault() {
            return true;
        }

        @Override
        public Object createUsingDefault(DeserializationContext context) {
            return constructor.get();
        }
    }
}
