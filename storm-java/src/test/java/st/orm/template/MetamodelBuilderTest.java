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
package st.orm.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.Ref;
import st.orm.template.model.Address_;
import st.orm.template.model.City;
import st.orm.template.model.Owner;
import st.orm.template.model.Owner_;
import st.orm.template.model.PetOwnerRef;
import st.orm.template.model.PetOwnerRef_;

/**
 * Writes entities built with the builder the metamodel processor generates on an entity's metamodel.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@SpringBootTest
@Sql("/data.sql")
public class MetamodelBuilderTest {

    @Autowired
    private ORMTemplate orm;

    @Test
    public void insertsAnEntityBuiltWithoutItsGeneratedKey() {
        var owners = orm.entity(Owner.class);
        var city = orm.entity(City.class).getById(1);
        var owner = owners.insertAndFetch(Owner_.builder()
                .firstName("Betty")
                .lastName("Davis")
                .address(Address_.builder().address("638 Cardinal Ave.").city(city).build())
                .build());
        assertNotNull(owner.id());
        assertEquals("Davis", owners.getById(owner.id()).lastName());
    }

    @Test
    public void updatesACopyWithOneComponentChanged() {
        var owners = orm.entity(Owner.class);
        var owner = owners.getById(1);
        owners.update(Owner_.builder(owner).lastName("Smith").build());
        var updated = owners.getById(1);
        assertEquals("Smith", updated.lastName());
        assertEquals(owner.firstName(), updated.firstName());
        assertEquals(owner.address(), updated.address());
    }

    @Test
    public void setsAReferenceByItsEntityOrPrimaryKey() {
        var pets = orm.entity(PetOwnerRef.class);
        var pet = pets.getById(1);
        pets.update(PetOwnerRef_.builder(pet).owner(2).build());
        assertEquals(Ref.of(Owner.class, 2), pets.getById(1).owner());
        pets.update(PetOwnerRef_.builder(pet).owner(orm.entity(Owner.class).getById(3)).build());
        assertEquals(Ref.of(Owner.class, 3), pets.getById(1).owner());
        pets.update(PetOwnerRef_.builder(pet).owner((Owner) null).build());
        assertNull(pets.getById(1).owner());
    }

    @Test
    public void refusesAnEntityThatMissesARequiredComponent() {
        var exception = assertThrows(IllegalStateException.class,
                () -> Owner_.builder().firstName("Betty").build());
        assertEquals("Cannot build Owner: no value for lastName, address.", exception.getMessage());
    }
}
