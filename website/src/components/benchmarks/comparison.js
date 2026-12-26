// Written by scripts/comparison.mjs from the storm-benchmarks repository. Do not edit.
export const MODELS = {
  "storm": {
    "file": "Entities.kt",
    "language": "kotlin",
    "href": "https://github.com/storm-orm/storm-benchmarks/blob/main/bench-storm/src/main/kotlin/st/orm/benchmarks/storm/Entities.kt",
    "source": "data class City(\n    @PK val id: Long = 0,\n    val name: String,\n) : Entity<Long>\n\ndata class Owner(\n    @PK val id: Long = 0,\n    val firstName: String,\n    val lastName: String,\n    val address: String,\n    val telephone: String,\n    @FK val city: City,\n) : Entity<Long>\n\n// OwnerCityRef: made for one workload, counted with its queries\n\ndata class PetType(\n    @PK val id: Long = 0,\n    val name: String,\n) : Entity<Long>\n\ndata class Pet(\n    @PK val id: Long = 0,\n    val name: String,\n    val birthDate: LocalDate,\n    @FK val type: Ref<PetType>,\n    @FK val owner: Owner,\n) : Entity<Long>\n\ndata class Visit(\n    @PK val id: Long = 0,\n    @FK val pet: Ref<Pet>,\n    val visitDate: LocalDate,\n    val description: String,\n) : Entity<Long>\n\ndata class PetRow(val petName: String, val ownerLastName: String, val cityName: String)\n\n@ProjectionOf(Owner::class)\ndata class OwnerWithPets(\n    @PK val id: Long,\n    val firstName: String,\n    val lastName: String,\n    val address: String,\n    val telephone: String,\n    @FK val city: City,\n    val pets: List<PetView>,\n) : Projection<Long>\n\n@ProjectionOf(Pet::class)\ndata class PetView(\n    @PK val id: Long,\n    val name: String,\n    val birthDate: LocalDate,\n    @FK val type: Ref<PetType>,\n) : Projection<Long>"
  },
  "hibernate": {
    "file": "hibernate/",
    "language": "java",
    "href": "https://github.com/storm-orm/storm-benchmarks/tree/main/bench-hibernate/src/main/java/st/orm/benchmarks/hibernate",
    "source": "@Entity\npublic class City {\n\n    @Id\n    @GeneratedValue(strategy = GenerationType.IDENTITY)\n    private Long id;\n\n    private String name;\n\n    public Long getId() {\n        return id;\n    }\n\n    public String getName() {\n        return name;\n    }\n}\n\n@Entity\n@DynamicUpdate\npublic class Owner {\n\n    @Id\n    @GeneratedValue(strategy = GenerationType.SEQUENCE)\n    private Long id;\n\n    private String firstName;\n\n    private String lastName;\n\n    private String address;\n\n    private String telephone;\n\n    @ManyToOne(fetch = FetchType.LAZY)\n    private City city;\n\n    @OneToMany(mappedBy = \"owner\", cascade = CascadeType.PERSIST)\n    private List<Pet> pets = new ArrayList<>();\n\n    protected Owner() {\n    }\n\n    public Owner(String firstName, String lastName, String address, String telephone, City city) {\n        this.firstName = firstName;\n        this.lastName = lastName;\n        this.address = address;\n        this.telephone = telephone;\n        this.city = city;\n    }\n\n    public Long getId() {\n        return id;\n    }\n\n    public String getTelephone() {\n        return telephone;\n    }\n\n    public void setTelephone(String telephone) {\n        this.telephone = telephone;\n    }\n\n    public List<Pet> getPets() {\n        return pets;\n    }\n}\n\n@Entity\npublic class PetType {\n\n    @Id\n    @GeneratedValue(strategy = GenerationType.IDENTITY)\n    private Long id;\n\n    private String name;\n\n    public Long getId() {\n        return id;\n    }\n}\n\n@Entity\npublic class Pet {\n\n    @Id\n    @GeneratedValue(strategy = GenerationType.SEQUENCE)\n    private Long id;\n\n    private String name;\n\n    private LocalDate birthDate;\n\n    @ManyToOne(fetch = FetchType.LAZY)\n    private PetType type;\n\n    @ManyToOne(fetch = FetchType.LAZY)\n    private Owner owner;\n\n    @OneToMany(mappedBy = \"pet\", cascade = CascadeType.PERSIST)\n    private List<Visit> visits = new ArrayList<>();\n\n    protected Pet() {\n    }\n\n    public Pet(String name, LocalDate birthDate, PetType type, Owner owner) {\n        this.name = name;\n        this.birthDate = birthDate;\n        this.type = type;\n        this.owner = owner;\n    }\n\n    public Long getId() {\n        return id;\n    }\n\n    public List<Visit> getVisits() {\n        return visits;\n    }\n}\n\n@Entity\npublic class Visit {\n\n    @Id\n    @GeneratedValue(strategy = GenerationType.SEQUENCE)\n    private Long id;\n\n    @ManyToOne(fetch = FetchType.LAZY)\n    private Pet pet;\n\n    private LocalDate visitDate;\n\n    private String description;\n\n    protected Visit() {\n    }\n\n    public Visit(Pet pet, LocalDate visitDate, String description) {\n        this.pet = pet;\n        this.visitDate = visitDate;\n        this.description = description;\n    }\n\n    public Long getId() {\n        return id;\n    }\n\n    public String getDescription() {\n        return description;\n    }\n\n    public void setDescription(String description) {\n        this.description = description;\n    }\n}\n\npublic record PetRow(String petName, String ownerLastName, String cityName) {\n}"
  },
  "hibernateLombok": {
    "file": "hibernate/",
    "language": "java",
    "href": "https://github.com/storm-orm/storm-benchmarks/tree/main/bench-hibernate/src/lombok/java/st/orm/benchmarks/hibernate",
    "source": "@Entity\n@Getter\npublic class City {\n\n    @Id\n    @GeneratedValue(strategy = GenerationType.IDENTITY)\n    private Long id;\n\n    private String name;\n}\n\n@Entity\n@DynamicUpdate\n@Getter\npublic class Owner {\n\n    @Id\n    @GeneratedValue(strategy = GenerationType.SEQUENCE)\n    private Long id;\n\n    private String firstName;\n\n    private String lastName;\n\n    private String address;\n\n    @Setter\n    private String telephone;\n\n    @ManyToOne(fetch = FetchType.LAZY)\n    private City city;\n\n    @OneToMany(mappedBy = \"owner\", cascade = CascadeType.PERSIST)\n    private List<Pet> pets = new ArrayList<>();\n\n    protected Owner() {\n    }\n\n    public Owner(String firstName, String lastName, String address, String telephone, City city) {\n        this.firstName = firstName;\n        this.lastName = lastName;\n        this.address = address;\n        this.telephone = telephone;\n        this.city = city;\n    }\n}\n\n@Entity\n@Getter\npublic class PetType {\n\n    @Id\n    @GeneratedValue(strategy = GenerationType.IDENTITY)\n    private Long id;\n\n    private String name;\n}\n\n@Entity\n@Getter\npublic class Pet {\n\n    @Id\n    @GeneratedValue(strategy = GenerationType.SEQUENCE)\n    private Long id;\n\n    private String name;\n\n    private LocalDate birthDate;\n\n    @ManyToOne(fetch = FetchType.LAZY)\n    private PetType type;\n\n    @ManyToOne(fetch = FetchType.LAZY)\n    private Owner owner;\n\n    @OneToMany(mappedBy = \"pet\", cascade = CascadeType.PERSIST)\n    private List<Visit> visits = new ArrayList<>();\n\n    protected Pet() {\n    }\n\n    public Pet(String name, LocalDate birthDate, PetType type, Owner owner) {\n        this.name = name;\n        this.birthDate = birthDate;\n        this.type = type;\n        this.owner = owner;\n    }\n}\n\n@Entity\n@Getter\npublic class Visit {\n\n    @Id\n    @GeneratedValue(strategy = GenerationType.SEQUENCE)\n    private Long id;\n\n    @ManyToOne(fetch = FetchType.LAZY)\n    private Pet pet;\n\n    private LocalDate visitDate;\n\n    @Setter\n    private String description;\n\n    protected Visit() {\n    }\n\n    public Visit(Pet pet, LocalDate visitDate, String description) {\n        this.pet = pet;\n        this.visitDate = visitDate;\n        this.description = description;\n    }\n}\n\npublic record PetRow(String petName, String ownerLastName, String cityName) {\n}"
  },
  "exposed": {
    "file": "Tables.kt",
    "language": "kotlin",
    "href": "https://github.com/storm-orm/storm-benchmarks/blob/main/bench-exposed/src/main/kotlin/st/orm/benchmarks/exposed/Tables.kt",
    "source": "object Cities : Table(\"city\") {\n    val id = long(\"id\").autoIncrement()\n    val name = varchar(\"name\", 100)\n    override val primaryKey = PrimaryKey(id)\n}\n\nobject Owners : Table(\"owner\") {\n    val id = long(\"id\").autoIncrement()\n    val firstName = varchar(\"first_name\", 50)\n    val lastName = varchar(\"last_name\", 50)\n    val address = varchar(\"address\", 120)\n    val telephone = varchar(\"telephone\", 20)\n    val cityId = long(\"city_id\").references(Cities.id)\n    override val primaryKey = PrimaryKey(id)\n}\n\nobject PetTypes : Table(\"pet_type\") {\n    val id = long(\"id\").autoIncrement()\n    val name = varchar(\"name\", 50)\n    override val primaryKey = PrimaryKey(id)\n}\n\nobject Pets : Table(\"pet\") {\n    val id = long(\"id\").autoIncrement()\n    val name = varchar(\"name\", 50)\n    val birthDate = date(\"birth_date\")\n    val typeId = long(\"type_id\").references(PetTypes.id)\n    val ownerId = long(\"owner_id\").references(Owners.id)\n    override val primaryKey = PrimaryKey(id)\n}\n\nobject Visits : Table(\"visit\") {\n    val id = long(\"id\").autoIncrement()\n    val petId = long(\"pet_id\").references(Pets.id)\n    val visitDate = date(\"visit_date\")\n    val description = varchar(\"description\", 200)\n    override val primaryKey = PrimaryKey(id)\n}\n\ndata class City(val id: Long, val name: String)\n\ndata class Owner(\n    val id: Long,\n    val firstName: String,\n    val lastName: String,\n    val address: String,\n    val telephone: String,\n    val city: City,\n)\n\ndata class Pet(\n    val id: Long,\n    val name: String,\n    val birthDate: LocalDate,\n    val typeId: Long,\n    val owner: Owner,\n)\n\ndata class Visit(\n    val id: Long,\n    val petId: Long,\n    val visitDate: LocalDate,\n    val description: String,\n)\n\ndata class PetRow(val petName: String, val ownerLastName: String, val cityName: String)\n\ndata class OwnerWithPets(val owner: Owner, val pets: List<Pet>)"
  },
  "exposedDao": {
    "file": "Entities.kt",
    "language": "kotlin",
    "href": "https://github.com/storm-orm/storm-benchmarks/blob/main/bench-exposed-dao/src/main/kotlin/st/orm/benchmarks/exposeddao/Entities.kt",
    "source": "object Cities : LongIdTable(\"city\") {\n    val name = varchar(\"name\", 100)\n}\n\nobject Owners : LongIdTable(\"owner\") {\n    val firstName = varchar(\"first_name\", 50)\n    val lastName = varchar(\"last_name\", 50)\n    val address = varchar(\"address\", 120)\n    val telephone = varchar(\"telephone\", 20)\n    val cityId = reference(\"city_id\", Cities)\n}\n\nobject PetTypes : LongIdTable(\"pet_type\") {\n    val name = varchar(\"name\", 50)\n}\n\nobject Pets : LongIdTable(\"pet\") {\n    val name = varchar(\"name\", 50)\n    val birthDate = date(\"birth_date\")\n    val typeId = reference(\"type_id\", PetTypes)\n    val ownerId = reference(\"owner_id\", Owners)\n}\n\nobject Visits : LongIdTable(\"visit\") {\n    val petId = reference(\"pet_id\", Pets)\n    val visitDate = date(\"visit_date\")\n    val description = varchar(\"description\", 200)\n}\n\nclass CityDao(id: EntityID<Long>) : LongEntity(id) {\n    companion object : LongEntityClass<CityDao>(Cities)\n\n    var name by Cities.name\n}\n\nclass OwnerDao(id: EntityID<Long>) : LongEntity(id) {\n    companion object : LongEntityClass<OwnerDao>(Owners)\n\n    var firstName by Owners.firstName\n    var lastName by Owners.lastName\n    var address by Owners.address\n    var telephone by Owners.telephone\n    var city by CityDao referencedOn Owners.cityId\n    val pets by PetDao referrersOn Pets.ownerId\n}\n\nclass PetDao(id: EntityID<Long>) : LongEntity(id) {\n    companion object : LongEntityClass<PetDao>(Pets)\n\n    var name by Pets.name\n    var birthDate by Pets.birthDate\n    var typeId by Pets.typeId\n    var owner by OwnerDao referencedOn Pets.ownerId\n}\n\nclass VisitDao(id: EntityID<Long>) : LongEntity(id) {\n    companion object : LongEntityClass<VisitDao>(Visits)\n\n    var petId by Visits.petId\n    var visitDate by Visits.visitDate\n    var description by Visits.description\n}\n\ndata class City(val id: Long, val name: String)\n\ndata class Owner(\n    val id: Long,\n    val firstName: String,\n    val lastName: String,\n    val address: String,\n    val telephone: String,\n    val city: City,\n)\n\ndata class Pet(\n    val id: Long,\n    val name: String,\n    val birthDate: LocalDate,\n    val typeId: Long,\n    val owner: Owner,\n)\n\ndata class Visit(\n    val id: Long,\n    val petId: Long,\n    val visitDate: LocalDate,\n    val description: String,\n)\n\ndata class PetRow(val petName: String, val ownerLastName: String, val cityName: String)\n\ndata class OwnerWithPets(val owner: Owner, val pets: List<Pet>)"
  },
  "ktorm": {
    "file": "Tables.kt",
    "language": "kotlin",
    "href": "https://github.com/storm-orm/storm-benchmarks/blob/main/bench-ktorm/src/main/kotlin/st/orm/benchmarks/ktorm/Tables.kt",
    "source": "interface City : Entity<City> {\n    companion object : Entity.Factory<City>()\n    val id: Long\n    var name: String\n}\n\ninterface Owner : Entity<Owner> {\n    companion object : Entity.Factory<Owner>()\n    val id: Long\n    var firstName: String\n    var lastName: String\n    var address: String\n    var telephone: String\n    var city: City\n}\n\ninterface Pet : Entity<Pet> {\n    companion object : Entity.Factory<Pet>()\n    val id: Long\n    var name: String\n    var birthDate: LocalDate\n    var typeId: Long\n    var owner: Owner\n}\n\ninterface Visit : Entity<Visit> {\n    companion object : Entity.Factory<Visit>()\n    val id: Long\n    var petId: Long\n    var visitDate: LocalDate\n    var description: String\n}\n\nobject Cities : Table<City>(\"city\") {\n    val id = long(\"id\").primaryKey().bindTo { it.id }\n    val name = varchar(\"name\").bindTo { it.name }\n}\n\nobject Owners : Table<Owner>(\"owner\") {\n    val id = long(\"id\").primaryKey().bindTo { it.id }\n    val firstName = varchar(\"first_name\").bindTo { it.firstName }\n    val lastName = varchar(\"last_name\").bindTo { it.lastName }\n    val address = varchar(\"address\").bindTo { it.address }\n    val telephone = varchar(\"telephone\").bindTo { it.telephone }\n    val cityId = long(\"city_id\").references(Cities) { it.city }\n}\n\nobject PetTypes : Table<Nothing>(\"pet_type\") {\n    val id = long(\"id\").primaryKey()\n    val name = varchar(\"name\")\n}\n\nobject Pets : Table<Pet>(\"pet\") {\n    val id = long(\"id\").primaryKey().bindTo { it.id }\n    val name = varchar(\"name\").bindTo { it.name }\n    val birthDate = date(\"birth_date\").bindTo { it.birthDate }\n    val typeId = long(\"type_id\").bindTo { it.typeId }\n    val ownerId = long(\"owner_id\").references(Owners) { it.owner }\n}\n\nobject Visits : Table<Visit>(\"visit\") {\n    val id = long(\"id\").primaryKey().bindTo { it.id }\n    val petId = long(\"pet_id\").bindTo { it.petId }\n    val visitDate = date(\"visit_date\").bindTo { it.visitDate }\n    val description = varchar(\"description\").bindTo { it.description }\n}\n\ndata class PetRow(val petName: String, val ownerLastName: String, val cityName: String)\n\ndata class OwnerWithPets(val owner: Owner, val pets: List<Pet>)"
  },
  "jimmer": {
    "file": "jimmer/",
    "language": "java",
    "href": "https://github.com/storm-orm/storm-benchmarks/tree/main/bench-jimmer/src/main/java/st/orm/benchmarks/jimmer",
    "source": "@Entity\npublic interface City {\n\n    @Id\n    long id();\n\n    String name();\n}\n\n@Entity\npublic interface Owner {\n\n    @Id\n    @GeneratedValue(strategy = GenerationType.IDENTITY)\n    long id();\n\n    String firstName();\n\n    String lastName();\n\n    String address();\n\n    String telephone();\n\n    @ManyToOne\n    City city();\n\n    @OneToMany(mappedBy = \"owner\")\n    List<Pet> pets();\n}\n\n@Entity\npublic interface PetType {\n\n    @Id\n    long id();\n\n    String name();\n}\n\n@Entity\npublic interface Pet {\n\n    @Id\n    @GeneratedValue(strategy = GenerationType.IDENTITY)\n    long id();\n\n    String name();\n\n    LocalDate birthDate();\n\n    @ManyToOne\n    PetType type();\n\n    @ManyToOne\n    Owner owner();\n}\n\n@Entity\npublic interface Visit {\n\n    @Id\n    @GeneratedValue(strategy = GenerationType.IDENTITY)\n    long id();\n\n    @ManyToOne\n    Pet pet();\n\n    LocalDate visitDate();\n\n    String description();\n}"
  },
  "hibernateKotlin": {
    "file": "Entities.kt",
    "language": "kotlin",
    "href": "https://github.com/storm-orm/storm-benchmarks/blob/main/kotlin-forms/src/main/kotlin/st/orm/benchmarks/forms/hibernate/Entities.kt",
    "source": "@Entity\nclass City(\n    var name: String,\n) {\n    @Id\n    @GeneratedValue(strategy = GenerationType.IDENTITY)\n    var id: Long? = null\n}\n\n@Entity\n@DynamicUpdate\nclass Owner(\n    var firstName: String,\n    var lastName: String,\n    var address: String,\n    var telephone: String,\n    @ManyToOne(fetch = FetchType.LAZY)\n    var city: City,\n) {\n    @Id\n    @GeneratedValue(strategy = GenerationType.SEQUENCE)\n    var id: Long? = null\n\n    @OneToMany(mappedBy = \"owner\", cascade = [CascadeType.PERSIST])\n    var pets: MutableList<Pet> = mutableListOf()\n}\n\n@Entity\nclass PetType(\n    var name: String,\n) {\n    @Id\n    @GeneratedValue(strategy = GenerationType.IDENTITY)\n    var id: Long? = null\n}\n\n@Entity\nclass Pet(\n    var name: String,\n    var birthDate: LocalDate,\n    @ManyToOne(fetch = FetchType.LAZY)\n    var type: PetType,\n    @ManyToOne(fetch = FetchType.LAZY)\n    var owner: Owner,\n) {\n    @Id\n    @GeneratedValue(strategy = GenerationType.SEQUENCE)\n    var id: Long? = null\n\n    @OneToMany(mappedBy = \"pet\", cascade = [CascadeType.PERSIST])\n    var visits: MutableList<Visit> = mutableListOf()\n}\n\n@Entity\nclass Visit(\n    @ManyToOne(fetch = FetchType.LAZY)\n    var pet: Pet,\n    var visitDate: LocalDate,\n    var description: String,\n) {\n    @Id\n    @GeneratedValue(strategy = GenerationType.SEQUENCE)\n    var id: Long? = null\n}\n\ndata class PetRow(val petName: String, val ownerLastName: String, val cityName: String)"
  },
  "jimmerKotlin": {
    "file": "jimmer/",
    "language": "kotlin",
    "href": "https://github.com/storm-orm/storm-benchmarks/tree/main/kotlin-forms/src/main/kotlin/st/orm/benchmarks/forms/jimmer",
    "source": "@Entity\ninterface City {\n    @Id\n    val id: Long\n    val name: String\n}\n\n@Entity\ninterface Owner {\n    @Id\n    @GeneratedValue(strategy = GenerationType.IDENTITY)\n    val id: Long\n    val firstName: String\n    val lastName: String\n    val address: String\n    val telephone: String\n    @ManyToOne\n    val city: City\n    @OneToMany(mappedBy = \"owner\")\n    val pets: List<Pet>\n}\n\n@Entity\ninterface PetType {\n    @Id\n    val id: Long\n    val name: String\n}\n\n@Entity\ninterface Pet {\n    @Id\n    @GeneratedValue(strategy = GenerationType.IDENTITY)\n    val id: Long\n    val name: String\n    val birthDate: LocalDate\n    @ManyToOne\n    val type: PetType\n    @ManyToOne\n    val owner: Owner\n}\n\n@Entity\ninterface Visit {\n    @Id\n    @GeneratedValue(strategy = GenerationType.IDENTITY)\n    val id: Long\n    @ManyToOne\n    val pet: Pet\n    val visitDate: LocalDate\n    val description: String\n}"
  },
  "stormJava": {
    "file": "Entities.java",
    "language": "java",
    "href": "https://github.com/storm-orm/storm-framework/blob/main/storm-java/src/test/java/st/orm/tutorial/comparison/Entities.java",
    "source": "record City(\n    @PK Long id,\n    String name\n) implements Entity<Long> {}\n\nrecord Owner(\n    @PK Long id,\n    String firstName,\n    String lastName,\n    String address,\n    String telephone,\n    @FK City city\n) implements Entity<Long> {}\n\n// OwnerCityRef: made for one workload, counted with its queries\n\nrecord PetType(\n    @PK Long id,\n    String name\n) implements Entity<Long> {}\n\nrecord Pet(\n    @PK Long id,\n    String name,\n    LocalDate birthDate,\n    @FK Ref<PetType> type,\n    @FK Owner owner\n) implements Entity<Long> {}\n\nrecord Visit(\n    @PK Long id,\n    @FK Ref<Pet> pet,\n    LocalDate visitDate,\n    String description\n) implements Entity<Long> {}\n\nrecord PetRow(String petName, String ownerLastName, String cityName) {}\n\n@ProjectionOf(Owner.class)\nrecord OwnerWithPets(\n    @PK Long id,\n    String firstName,\n    String lastName,\n    String address,\n    String telephone,\n    @FK City city,\n    List<PetView> pets\n) implements Projection<Long> {}\n\n@ProjectionOf(Pet.class)\nrecord PetView(\n    @PK Long id,\n    String name,\n    LocalDate birthDate,\n    @FK Ref<PetType> type\n) implements Projection<Long> {}"
  }
};

// Per query its own text and, where it has any, the methods it shares with other queries.
export const QUERIES = {
  "storm": {
    "file": "StormBenchmark.kt",
    "language": "kotlin",
    "href": "https://github.com/storm-orm/storm-benchmarks/blob/main/bench-storm/src/jmh/kotlin/st/orm/benchmarks/storm/StormBenchmark.kt",
    "sources": {
      "singleRowById": [
        "fun singleRowById(id: Long) = visits.getById(id)"
      ],
      "joinWithMapping": [
        "fun joinWithMapping(base: Long, rows: Int) =\n    pets.findAll((Pet_.id greater base) and (Pet_.id lessEq base + rows))"
      ],
      "selectedColumns": [
        "fun selectedColumns(cityId: Long) =\n    pets.select(PetRow::class) { \"${Pet_.name}, ${Pet_.owner.lastName}, ${Pet_.owner.city.name}\" }\n        .where(Pet_.owner.city.id eq cityId)\n        .resultList"
      ],
      "dynamic": [
        "fun dynamic(filter: Params.DynamicFilter): List<PetRow> {\n    var query = pets.select(PetRow::class) { \"${Pet_.name}, ${Pet_.owner.lastName}, ${Pet_.owner.city.name}\" }\n        .where(Pet_.owner.city.id eq filter.cityId)\n    if (filter.byDate) query = query.where(Pet_.birthDate greaterEq filter.minBirthDate)\n    if (filter.byType) query = query.where(Pet_.type.id eq filter.typeId)\n    return query.resultList\n}"
      ],
      "keyset": [
        "fun keyset(cursor: Long) =\n    pets.scroll(Scrollable.of(Pet_.id, Dataset.PAGE_SIZE).after(cursor)).content"
      ],
      "objectGraph": [
        "fun objectGraph(cityId: Long) = ownersWithPets.select(OwnerWithPets_.city.id eq cityId)\n    .orderBy(OwnerWithPets_.id)\n    .resultList"
      ],
      "updateById": [
        "fun updateById(id: Long) = transactionBlocking {\n    val owner = owners.getById(id)\n    owner.copy(telephone = Params.toggleTelephone(owner.telephone)).also { owners.update(it) }\n}\n\n@DbTable(\"owner\")\n@DynamicUpdate(UpdateMode.FIELD)\ndata class OwnerCityRef(\n    @PK val id: Long = 0,\n    val firstName: String,\n    val lastName: String,\n    val address: String,\n    val telephone: String,\n    @FK val city: Ref<City>,\n) : Entity<Long>"
      ],
      "batchInsert": [
        "fun batchInsert(base: Int) = transactionBlocking {\n    val newVisits = (0 until Dataset.BATCH_SIZE).map { i ->\n        Visit(\n            pet = refById<Pet>(Params.petIdForBatch(base, i)),\n            visitDate = Dataset.visitDate(base + i),\n            description = Dataset.visitDescription(base + i),\n        )\n    }\n    visits.insertAndFetchIds(newVisits)\n}"
      ],
      "multiStatement": [
        "fun multiStatement(petId: Long) = transactionBlocking {\n    val visit = Visit(\n        pet = refById<Pet>(petId),\n        visitDate = Dataset.visitDate(petId),\n        description = Dataset.visitDescription(petId),\n    )\n    val id = visits.insertAndFetchId(visit)\n    visits.update(visit.copy(id = id, description = \"${visit.description} (rechecked)\"))\n    id\n}"
      ],
      "graphInsert": [
        "fun graphInsert(graphs: List<Params.GraphInsert>) = transactionBlocking {\n    val visits = graphs.map { graph ->\n        val seed = graph.seed\n        val owner = Owner(\n            firstName = Dataset.firstName(seed),\n            lastName = Dataset.lastName(seed),\n            address = Dataset.address(seed),\n            telephone = Dataset.telephone(seed),\n            city = City(id = graph.cityId, name = \"\"),\n        )\n        val pet = Pet(\n            name = Dataset.petName(seed),\n            birthDate = Dataset.petBirthDate(seed),\n            type = refById<PetType>(graph.typeId),\n            owner = owner,\n        )\n        Visit(\n            pet = Ref.of(pet),\n            visitDate = Dataset.visitDate(seed),\n            description = Dataset.visitDescription(seed),\n        )\n    }\n    orm.writeSet().insertAndFetchIds(visits)\n}"
      ]
    },
    "total": 77
  },
  "hibernate": {
    "file": "HibernateBenchmark.java",
    "language": "java",
    "href": "https://github.com/storm-orm/storm-benchmarks/blob/main/bench-hibernate/src/jmh/java/st/orm/benchmarks/hibernate/HibernateBenchmark.java",
    "sources": {
      "singleRowById": [
        "Visit singleRowById(long id) {\n    return sessionFactory.fromSession(session -> session.find(Visit.class, id));\n}"
      ],
      "joinWithMapping": [
        "List<Pet> joinWithMapping(long base, int rows) {\n    return sessionFactory.fromSession(session -> session\n            .createSelectionQuery(\n                    \"from Pet p join fetch p.owner o join fetch o.city where p.id > :base and p.id <= :top\",\n                    Pet.class)\n            .setParameter(\"base\", base)\n            .setParameter(\"top\", base + rows)\n            .getResultList());\n}"
      ],
      "selectedColumns": [
        "List<PetRow> selectedColumns(long cityId) {\n    return sessionFactory.fromSession(session -> session\n            .createSelectionQuery(\n                    \"select p.name, o.lastName, c.name from Pet p join p.owner o join o.city c where c.id = :cityId\",\n                    PetRow.class)\n            .setParameter(\"cityId\", cityId)\n            .getResultList());\n}"
      ],
      "dynamic": [
        "List<PetRow> dynamic(Params.DynamicFilter filter) {\n    StringBuilder hql = new StringBuilder(\n            \"select p.name, o.lastName, c.name from Pet p join p.owner o join o.city c where o.city.id = :cityId\");\n    if (filter.byDate()) {\n        hql.append(\" and p.birthDate >= :minDate\");\n    }\n    if (filter.byType()) {\n        hql.append(\" and p.type.id = :typeId\");\n    }\n    return sessionFactory.fromSession(session -> {\n        var query = session.createSelectionQuery(hql.toString(), PetRow.class)\n                .setParameter(\"cityId\", filter.cityId());\n        if (filter.byDate()) {\n            query.setParameter(\"minDate\", filter.minBirthDate());\n        }\n        if (filter.byType()) {\n            query.setParameter(\"typeId\", filter.typeId());\n        }\n        return query.getResultList();\n    });\n}"
      ],
      "keyset": [
        "List<Pet> keyset(long cursor) {\n    return sessionFactory.fromSession(session -> session\n            .createSelectionQuery(\n                    \"from Pet p join fetch p.owner o join fetch o.city where p.id > :cursor order by p.id limit \"\n                            + Dataset.PAGE_SIZE,\n                    Pet.class)\n            .setParameter(\"cursor\", cursor)\n            .getResultList());\n}"
      ],
      "objectGraph": [
        "List<Owner> objectGraph(long cityId) {\n    return sessionFactory.fromSession(session -> session\n            .createSelectionQuery(\n                    \"from Owner o join fetch o.pets join fetch o.city where o.city.id = :cityId order by o.id\",\n                    Owner.class)\n            .setParameter(\"cityId\", cityId)\n            .getResultList());\n}"
      ],
      "updateById": [
        "Owner updateById(long id) {\n    return sessionFactory.fromTransaction(session -> {\n        Owner owner = session.find(Owner.class, id);\n        owner.setTelephone(Params.toggleTelephone(owner.getTelephone()));\n        return owner;\n    });\n}"
      ],
      "batchInsert": [
        "List<Long> batchInsert(int base) {\n    return sessionFactory.fromTransaction(session -> {\n        List<Visit> visits = new ArrayList<>(Dataset.BATCH_SIZE);\n        for (int i = 0; i < Dataset.BATCH_SIZE; i++) {\n            Pet pet = session.getReference(Pet.class, Params.petIdForBatch(base, i));\n            Visit visit = new Visit(pet, Dataset.visitDate(base + i), Dataset.visitDescription(base + i));\n            session.persist(visit);\n            visits.add(visit);\n        }\n        session.flush();\n        return visits.stream().map(Visit::getId).toList();\n    });\n}"
      ],
      "multiStatement": [
        "Long multiStatement(long petId) {\n    return sessionFactory.fromTransaction(session -> {\n        Pet pet = session.getReference(Pet.class, petId);\n        Visit visit = new Visit(pet, Dataset.visitDate(petId), Dataset.visitDescription(petId));\n        session.persist(visit);\n        session.flush();\n        visit.setDescription(visit.getDescription() + \" (rechecked)\");\n        return visit.getId();\n    });\n}"
      ],
      "graphInsert": [
        "List<Long> graphInsert(List<Params.GraphInsert> graphs) {\n    return sessionFactory.fromTransaction(session -> {\n        List<Visit> visits = new ArrayList<>(graphs.size());\n        for (Params.GraphInsert graph : graphs) {\n            int seed = graph.seed();\n            Owner owner = new Owner(Dataset.firstName(seed), Dataset.lastName(seed), Dataset.address(seed),\n                    Dataset.telephone(seed), session.getReference(City.class, graph.cityId()));\n            Pet pet = new Pet(Dataset.petName(seed), Dataset.petBirthDate(seed),\n                    session.getReference(PetType.class, graph.typeId()), owner);\n            owner.getPets().add(pet);\n            Visit visit = new Visit(pet, Dataset.visitDate(seed), Dataset.visitDescription(seed));\n            pet.getVisits().add(visit);\n            session.persist(owner);\n            visits.add(visit);\n        }\n        session.flush();\n        return visits.stream().map(Visit::getId).toList();\n    });\n}"
      ]
    },
    "total": 107
  },
  "jooq": {
    "file": "JooqBenchmark.java",
    "language": "java",
    "href": "https://github.com/storm-orm/storm-benchmarks/blob/main/bench-jooq/src/jmh/java/st/orm/benchmarks/jooq/JooqBenchmark.java",
    "sources": {
      "singleRowById": [
        "Visit singleRowById(long id) {\n    return ctx.select(VISIT.ID, VISIT.PET_ID, VISIT.VISIT_DATE, VISIT.DESCRIPTION)\n            .from(VISIT)\n            .where(VISIT.ID.eq(id))\n            .fetchOne(Records.mapping(Visit::new));\n}"
      ],
      "joinWithMapping": [
        "List<Pet> joinWithMapping(long base, int rows) {\n    return ctx.select(\n                    PET.ID, PET.NAME, PET.BIRTH_DATE, PET.TYPE_ID,\n                    row(OWNER.ID, OWNER.FIRST_NAME, OWNER.LAST_NAME, OWNER.ADDRESS, OWNER.TELEPHONE,\n                            row(CITY.ID, CITY.NAME).mapping(City::new)).mapping(Owner::new))\n            .from(PET)\n            .join(OWNER).on(PET.OWNER_ID.eq(OWNER.ID))\n            .join(CITY).on(OWNER.CITY_ID.eq(CITY.ID))\n            .where(PET.ID.gt(base).and(PET.ID.le(base + rows)))\n            .fetch(Records.mapping(Pet::new));\n}"
      ],
      "selectedColumns": [
        "List<PetRow> selectedColumns(long cityId) {\n    return ctx.select(PET.NAME, OWNER.LAST_NAME, CITY.NAME)\n            .from(PET)\n            .join(OWNER).on(PET.OWNER_ID.eq(OWNER.ID))\n            .join(CITY).on(OWNER.CITY_ID.eq(CITY.ID))\n            .where(OWNER.CITY_ID.eq(cityId))\n            .fetch(Records.mapping(PetRow::new));\n}"
      ],
      "dynamic": [
        "List<PetRow> dynamic(Params.DynamicFilter filter) {\n    Condition condition = OWNER.CITY_ID.eq(filter.cityId());\n    if (filter.byDate()) {\n        condition = condition.and(PET.BIRTH_DATE.ge(filter.minBirthDate()));\n    }\n    if (filter.byType()) {\n        condition = condition.and(PET.TYPE_ID.eq(filter.typeId()));\n    }\n    return ctx.select(PET.NAME, OWNER.LAST_NAME, CITY.NAME)\n            .from(PET)\n            .join(OWNER).on(PET.OWNER_ID.eq(OWNER.ID))\n            .join(CITY).on(OWNER.CITY_ID.eq(CITY.ID))\n            .where(condition)\n            .fetch(Records.mapping(PetRow::new));\n}"
      ],
      "keyset": [
        "List<Pet> keyset(long cursor) {\n    return ctx.select(\n                    PET.ID, PET.NAME, PET.BIRTH_DATE, PET.TYPE_ID,\n                    row(OWNER.ID, OWNER.FIRST_NAME, OWNER.LAST_NAME, OWNER.ADDRESS, OWNER.TELEPHONE,\n                            row(CITY.ID, CITY.NAME).mapping(City::new)).mapping(Owner::new))\n            .from(PET)\n            .join(OWNER).on(PET.OWNER_ID.eq(OWNER.ID))\n            .join(CITY).on(OWNER.CITY_ID.eq(CITY.ID))\n            .orderBy(PET.ID)\n            .seek(cursor)\n            .limit(DSL.inline(Dataset.PAGE_SIZE))\n            .fetch(Records.mapping(Pet::new));\n}"
      ],
      "objectGraph": [
        "List<OwnerWithPets> objectGraph(long cityId) {\n    return ctx.select(\n                    OWNER.ID, OWNER.FIRST_NAME, OWNER.LAST_NAME, OWNER.ADDRESS, OWNER.TELEPHONE,\n                    CITY.ID, CITY.NAME,\n                    multiset(\n                            select(PET.ID, PET.NAME, PET.BIRTH_DATE, PET.TYPE_ID)\n                                    .from(PET)\n                                    .where(PET.OWNER_ID.eq(OWNER.ID))))\n            .from(OWNER)\n            .join(CITY).on(OWNER.CITY_ID.eq(CITY.ID))\n            .where(OWNER.CITY_ID.eq(cityId))\n            .orderBy(OWNER.ID)\n            .fetch(record -> {\n                Owner owner = new Owner(record.value1(), record.value2(), record.value3(), record.value4(),\n                        record.value5(), new City(record.value6(), record.value7()));\n                List<Pet> pets = record.value8()\n                        .map(pet -> new Pet(pet.value1(), pet.value2(), pet.value3(), pet.value4(), owner));\n                return new OwnerWithPets(owner, pets);\n            });\n}"
      ],
      "updateById": [
        "Long updateById(long id) {\n    return ctx.transactionResult(transaction -> {\n        var record = transaction.dsl().fetchOne(OWNER, OWNER.ID.eq(id));\n        record.setTelephone(Params.toggleTelephone(record.getTelephone()));\n        record.store();\n        return record.getId();\n    });\n}"
      ],
      "batchInsert": [
        "List<Long> batchInsert(int base) {\n    return ctx.transactionResult(transaction -> {\n        var rows = IntStream.range(0, Dataset.BATCH_SIZE)\n                .mapToObj(i -> row(Params.petIdForBatch(base, i), Dataset.visitDate(base + i),\n                        Dataset.visitDescription(base + i)))\n                .toList();\n        return transaction.dsl().insertInto(VISIT, VISIT.PET_ID, VISIT.VISIT_DATE, VISIT.DESCRIPTION)\n                .valuesOfRows(rows)\n                .returning(VISIT.ID)\n                .fetch(VISIT.ID);\n    });\n}"
      ],
      "multiStatement": [
        "Long multiStatement(long petId) {\n    String description = Dataset.visitDescription(petId);\n    return ctx.transactionResult(transaction -> {\n        DSLContext c = transaction.dsl();\n        Long id = c.insertInto(VISIT, VISIT.PET_ID, VISIT.VISIT_DATE, VISIT.DESCRIPTION)\n                .values(petId, Dataset.visitDate(petId), description)\n                .returning(VISIT.ID)\n                .fetchOne()\n                .getId();\n        c.update(VISIT)\n                .set(VISIT.DESCRIPTION, description + \" (rechecked)\")\n                .where(VISIT.ID.eq(id))\n                .execute();\n        return id;\n    });\n}"
      ],
      "graphInsert": [
        "List<Long> graphInsert(List<Params.GraphInsert> graphs) {\n    return ctx.transactionResult(transaction -> {\n        DSLContext c = transaction.dsl();\n        List<Long> ownerIds = c.insertInto(OWNER,\n                        OWNER.FIRST_NAME, OWNER.LAST_NAME, OWNER.ADDRESS, OWNER.TELEPHONE, OWNER.CITY_ID)\n                .valuesOfRows(graphs.stream()\n                        .map(graph -> row(Dataset.firstName(graph.seed()), Dataset.lastName(graph.seed()),\n                                Dataset.address(graph.seed()), Dataset.telephone(graph.seed()), graph.cityId()))\n                        .toList())\n                .returning(OWNER.ID)\n                .fetch(OWNER.ID);\n        List<Long> petIds = c.insertInto(PET, PET.NAME, PET.BIRTH_DATE, PET.TYPE_ID, PET.OWNER_ID)\n                .valuesOfRows(IntStream.range(0, graphs.size())\n                        .mapToObj(i -> row(Dataset.petName(graphs.get(i).seed()),\n                                Dataset.petBirthDate(graphs.get(i).seed()), graphs.get(i).typeId(), ownerIds.get(i)))\n                        .toList())\n                .returning(PET.ID)\n                .fetch(PET.ID);\n        return c.insertInto(VISIT, VISIT.PET_ID, VISIT.VISIT_DATE, VISIT.DESCRIPTION)\n                .valuesOfRows(IntStream.range(0, graphs.size())\n                        .mapToObj(i -> row(petIds.get(i), Dataset.visitDate(graphs.get(i).seed()),\n                                Dataset.visitDescription(graphs.get(i).seed())))\n                        .toList())\n                .returning(VISIT.ID)\n                .fetch(VISIT.ID);\n    });\n}"
      ]
    },
    "total": 136
  },
  "exposed": {
    "file": "ExposedBenchmark.kt",
    "language": "kotlin",
    "href": "https://github.com/storm-orm/storm-benchmarks/blob/main/bench-exposed/src/jmh/kotlin/st/orm/benchmarks/exposed/ExposedBenchmark.kt",
    "sources": {
      "singleRowById": [
        "fun singleRowById(id: Long) = transaction(database) {\n    Visits.selectAll().where { Visits.id eq id }.single().toVisit()\n}",
        "private fun ResultRow.toVisit() = Visit(\n    id = this[Visits.id],\n    petId = this[Visits.petId],\n    visitDate = this[Visits.visitDate],\n    description = this[Visits.description],\n)"
      ],
      "joinWithMapping": [
        "fun joinWithMapping(base: Long, rows: Int) = transaction(database) {\n    (Pets innerJoin Owners innerJoin Cities)\n        .selectAll()\n        .where { (Pets.id greater base) and (Pets.id lessEq base + rows) }\n        .map { it.toPet() }\n}",
        "private fun ResultRow.toOwner() = Owner(\n    id = this[Owners.id],\n    firstName = this[Owners.firstName],\n    lastName = this[Owners.lastName],\n    address = this[Owners.address],\n    telephone = this[Owners.telephone],\n    city = City(this[Cities.id], this[Cities.name]),\n)\n\nprivate fun ResultRow.toPet(owner: Owner = toOwner()) = Pet(\n    id = this[Pets.id],\n    name = this[Pets.name],\n    birthDate = this[Pets.birthDate],\n    typeId = this[Pets.typeId],\n    owner = owner,\n)"
      ],
      "selectedColumns": [
        "fun selectedColumns(cityId: Long) = transaction(database) {\n    (Pets innerJoin Owners innerJoin Cities)\n        .select(Pets.name, Owners.lastName, Cities.name)\n        .where { Owners.cityId eq cityId }\n        .map { PetRow(it[Pets.name], it[Owners.lastName], it[Cities.name]) }\n}"
      ],
      "dynamic": [
        "fun dynamic(filter: Params.DynamicFilter) = transaction(database) {\n    val query = (Pets innerJoin Owners innerJoin Cities)\n        .select(Pets.name, Owners.lastName, Cities.name)\n        .where { Owners.cityId eq filter.cityId }\n    if (filter.byDate) query.andWhere { Pets.birthDate greaterEq filter.minBirthDate }\n    if (filter.byType) query.andWhere { Pets.typeId eq filter.typeId }\n    query.map { PetRow(it[Pets.name], it[Owners.lastName], it[Cities.name]) }\n}"
      ],
      "keyset": [
        "fun keyset(cursor: Long) = transaction(database) {\n    (Pets innerJoin Owners innerJoin Cities)\n        .selectAll()\n        .where { Pets.id greater cursor }\n        .orderBy(Pets.id)\n        .limit(Dataset.PAGE_SIZE)\n        .map { it.toPet() }\n}",
        "private fun ResultRow.toOwner() = Owner(\n    id = this[Owners.id],\n    firstName = this[Owners.firstName],\n    lastName = this[Owners.lastName],\n    address = this[Owners.address],\n    telephone = this[Owners.telephone],\n    city = City(this[Cities.id], this[Cities.name]),\n)\n\nprivate fun ResultRow.toPet(owner: Owner = toOwner()) = Pet(\n    id = this[Pets.id],\n    name = this[Pets.name],\n    birthDate = this[Pets.birthDate],\n    typeId = this[Pets.typeId],\n    owner = owner,\n)"
      ],
      "objectGraph": [
        "fun objectGraph(cityId: Long) = transaction(database) {\n    (Owners innerJoin Cities innerJoin Pets)\n        .selectAll()\n        .where { Owners.cityId eq cityId }\n        .orderBy(Owners.id)\n        .groupBy { it[Owners.id] }\n        .map { (_, rows) ->\n            val owner = rows.first().toOwner()\n            OwnerWithPets(owner, rows.map { it.toPet(owner) })\n        }\n}",
        "private fun ResultRow.toOwner() = Owner(\n    id = this[Owners.id],\n    firstName = this[Owners.firstName],\n    lastName = this[Owners.lastName],\n    address = this[Owners.address],\n    telephone = this[Owners.telephone],\n    city = City(this[Cities.id], this[Cities.name]),\n)\n\nprivate fun ResultRow.toPet(owner: Owner = toOwner()) = Pet(\n    id = this[Pets.id],\n    name = this[Pets.name],\n    birthDate = this[Pets.birthDate],\n    typeId = this[Pets.typeId],\n    owner = owner,\n)"
      ],
      "updateById": [
        "fun updateById(id: Long) = transaction(database) {\n    val row = Owners.selectAll().where { Owners.id eq id }.single()\n    val telephone = Params.toggleTelephone(row[Owners.telephone])\n    Owners.update({ Owners.id eq id }) { it[Owners.telephone] = telephone }\n    telephone\n}"
      ],
      "batchInsert": [
        "fun batchInsert(base: Int) = transaction(database) {\n    Visits.batchInsert(0 until Dataset.BATCH_SIZE, useMultiRowValues = true) { i ->\n        this[Visits.petId] = Params.petIdForBatch(base, i)\n        this[Visits.visitDate] = Dataset.visitDate(base + i)\n        this[Visits.description] = Dataset.visitDescription(base + i)\n    }.map { it[Visits.id] }\n}"
      ],
      "multiStatement": [
        "fun multiStatement(petId: Long) = transaction(database) {\n    val inserted = Visits.insert {\n        it[Visits.petId] = petId\n        it[Visits.visitDate] = Dataset.visitDate(petId)\n        it[Visits.description] = Dataset.visitDescription(petId)\n    }\n    val id = inserted[Visits.id]\n    val description = inserted[Visits.description]\n    Visits.update({ Visits.id eq id }) { it[Visits.description] = \"$description (rechecked)\" }\n    id\n}"
      ],
      "graphInsert": [
        "fun graphInsert(graphs: List<Params.GraphInsert>) = transaction(database) {\n    val ownerIds = Owners.batchInsert(graphs, useMultiRowValues = true) { graph ->\n        this[Owners.firstName] = Dataset.firstName(graph.seed)\n        this[Owners.lastName] = Dataset.lastName(graph.seed)\n        this[Owners.address] = Dataset.address(graph.seed)\n        this[Owners.telephone] = Dataset.telephone(graph.seed)\n        this[Owners.cityId] = graph.cityId\n    }.map { it[Owners.id] }\n    val petIds = Pets.batchInsert(graphs.indices, useMultiRowValues = true) { i ->\n        val graph = graphs[i]\n        this[Pets.name] = Dataset.petName(graph.seed)\n        this[Pets.birthDate] = Dataset.petBirthDate(graph.seed)\n        this[Pets.typeId] = graph.typeId\n        this[Pets.ownerId] = ownerIds[i]\n    }.map { it[Pets.id] }\n    Visits.batchInsert(graphs.indices, useMultiRowValues = true) { i ->\n        val graph = graphs[i]\n        this[Visits.petId] = petIds[i]\n        this[Visits.visitDate] = Dataset.visitDate(graph.seed)\n        this[Visits.description] = Dataset.visitDescription(graph.seed)\n    }.map { it[Visits.id] }\n}"
      ]
    },
    "total": 109
  },
  "exposedDao": {
    "file": "ExposedDaoBenchmark.kt",
    "language": "kotlin",
    "href": "https://github.com/storm-orm/storm-benchmarks/blob/main/bench-exposed-dao/src/jmh/kotlin/st/orm/benchmarks/exposeddao/ExposedDaoBenchmark.kt",
    "sources": {
      "singleRowById": [
        "fun singleRowById(id: Long) = transaction(database) {\n    VisitDao.findById(id)!!.toVisit()\n}",
        "private fun VisitDao.toVisit() = Visit(\n    id = id.value,\n    petId = petId.value,\n    visitDate = visitDate,\n    description = description,\n)"
      ],
      "joinWithMapping": [
        "fun joinWithMapping(base: Long, rows: Int) = transaction(database) {\n    PetDao.find { (Pets.id greater base) and (Pets.id lessEq base + rows) }\n        .with(PetDao::owner, OwnerDao::city)\n        .map { it.toPet() }\n}",
        "private fun CityDao.toCity() = City(id.value, name)\n\nprivate fun OwnerDao.toOwner() = Owner(\n    id = id.value,\n    firstName = firstName,\n    lastName = lastName,\n    address = address,\n    telephone = telephone,\n    city = city.toCity(),\n)\n\nprivate fun PetDao.toPet(owner: Owner = this.owner.toOwner()) = Pet(\n    id = id.value,\n    name = name,\n    birthDate = birthDate,\n    typeId = typeId.value,\n    owner = owner,\n)"
      ],
      "selectedColumns": [
        "fun selectedColumns(cityId: Long) = transaction(database) {\n    (Pets innerJoin Owners innerJoin Cities)\n        .select(Pets.name, Owners.lastName, Cities.name)\n        .where { Owners.cityId eq cityId }\n        .map { PetRow(it[Pets.name], it[Owners.lastName], it[Cities.name]) }\n}"
      ],
      "dynamic": [
        "fun dynamic(filter: Params.DynamicFilter) = transaction(database) {\n    val query = (Pets innerJoin Owners innerJoin Cities)\n        .select(Pets.name, Owners.lastName, Cities.name)\n        .where { Owners.cityId eq filter.cityId }\n    if (filter.byDate) query.andWhere { Pets.birthDate greaterEq filter.minBirthDate }\n    if (filter.byType) query.andWhere { Pets.typeId eq filter.typeId }\n    query.map { PetRow(it[Pets.name], it[Owners.lastName], it[Cities.name]) }\n}"
      ],
      "keyset": [
        "fun keyset(cursor: Long) = transaction(database) {\n    PetDao.find { Pets.id greater cursor }\n        .orderBy(Pets.id to SortOrder.ASC)\n        .limit(Dataset.PAGE_SIZE)\n        .with(PetDao::owner, OwnerDao::city)\n        .map { it.toPet() }\n}",
        "private fun CityDao.toCity() = City(id.value, name)\n\nprivate fun OwnerDao.toOwner() = Owner(\n    id = id.value,\n    firstName = firstName,\n    lastName = lastName,\n    address = address,\n    telephone = telephone,\n    city = city.toCity(),\n)\n\nprivate fun PetDao.toPet(owner: Owner = this.owner.toOwner()) = Pet(\n    id = id.value,\n    name = name,\n    birthDate = birthDate,\n    typeId = typeId.value,\n    owner = owner,\n)"
      ],
      "objectGraph": [
        "fun objectGraph(cityId: Long) = transaction(database) {\n    OwnerDao.find { Owners.cityId eq cityId }\n        .orderBy(Owners.id to SortOrder.ASC)\n        .with(OwnerDao::city, OwnerDao::pets)\n        .map { dao ->\n            val owner = dao.toOwner()\n            OwnerWithPets(owner, dao.pets.map { it.toPet(owner) })\n        }\n}",
        "private fun CityDao.toCity() = City(id.value, name)\n\nprivate fun OwnerDao.toOwner() = Owner(\n    id = id.value,\n    firstName = firstName,\n    lastName = lastName,\n    address = address,\n    telephone = telephone,\n    city = city.toCity(),\n)\n\nprivate fun PetDao.toPet(owner: Owner = this.owner.toOwner()) = Pet(\n    id = id.value,\n    name = name,\n    birthDate = birthDate,\n    typeId = typeId.value,\n    owner = owner,\n)"
      ],
      "updateById": [
        "fun updateById(id: Long) = transaction(database) {\n    val dao = OwnerDao.findById(id) ?: error(\"owner not found\")\n    dao.telephone = Params.toggleTelephone(dao.telephone)\n    dao\n}"
      ],
      "batchInsert": [
        "fun batchInsert(base: Int) = transaction(database) {\n    val daos = (0 until Dataset.BATCH_SIZE).map { i ->\n        VisitDao.new {\n            petId = EntityID(Params.petIdForBatch(base, i), Pets)\n            visitDate = Dataset.visitDate(base + i)\n            description = Dataset.visitDescription(base + i)\n        }\n    }\n    daos.map { it.id.value }\n}"
      ],
      "multiStatement": [
        "fun multiStatement(pid: Long) = transaction(database) {\n    val dao = VisitDao.new {\n        this.petId = EntityID(pid, Pets)\n        visitDate = Dataset.visitDate(pid)\n        description = Dataset.visitDescription(pid)\n    }\n    val id = dao.id.value\n    dao.description = dao.description + \" (rechecked)\"\n    id\n}"
      ],
      "graphInsert": [
        "fun graphInsert(graphs: List<Params.GraphInsert>) = transaction(database) {\n    val ownerIds = Owners.batchInsert(graphs, useMultiRowValues = true) { graph ->\n        this[Owners.firstName] = Dataset.firstName(graph.seed)\n        this[Owners.lastName] = Dataset.lastName(graph.seed)\n        this[Owners.address] = Dataset.address(graph.seed)\n        this[Owners.telephone] = Dataset.telephone(graph.seed)\n        this[Owners.cityId] = graph.cityId\n    }.map { it[Owners.id] }\n    val petIds = Pets.batchInsert(graphs.indices, useMultiRowValues = true) { i ->\n        val graph = graphs[i]\n        this[Pets.name] = Dataset.petName(graph.seed)\n        this[Pets.birthDate] = Dataset.petBirthDate(graph.seed)\n        this[Pets.typeId] = graph.typeId\n        this[Pets.ownerId] = ownerIds[i]\n    }.map { it[Pets.id] }\n    Visits.batchInsert(graphs.indices, useMultiRowValues = true) { i ->\n        val graph = graphs[i]\n        this[Visits.petId] = petIds[i]\n        this[Visits.visitDate] = Dataset.visitDate(graph.seed)\n        this[Visits.description] = Dataset.visitDescription(graph.seed)\n    }.map { it[Visits.id].value }\n}"
      ]
    },
    "total": 107
  },
  "ktorm": {
    "file": "KtormBenchmark.kt",
    "language": "kotlin",
    "href": "https://github.com/storm-orm/storm-benchmarks/blob/main/bench-ktorm/src/jmh/kotlin/st/orm/benchmarks/ktorm/KtormBenchmark.kt",
    "sources": {
      "singleRowById": [
        "fun singleRowById(id: Long) =\n    database.sequenceOf(Visits).find { it.id eq id }!!"
      ],
      "joinWithMapping": [
        "fun joinWithMapping(base: Long, rows: Int) = database.sequenceOf(Pets)\n    .filter { (it.id greater base) and (it.id lessEq base + rows) }\n    .toList()"
      ],
      "selectedColumns": [
        "fun selectedColumns(cityId: Long) = database.from(Pets)\n    .innerJoin(Owners, on = Pets.ownerId eq Owners.id)\n    .innerJoin(Cities, on = Owners.cityId eq Cities.id)\n    .select(Pets.name, Owners.lastName, Cities.name)\n    .where { Owners.cityId eq cityId }\n    .map { PetRow(it[Pets.name]!!, it[Owners.lastName]!!, it[Cities.name]!!) }"
      ],
      "dynamic": [
        "fun dynamic(filter: Params.DynamicFilter) = database.from(Pets)\n    .innerJoin(Owners, on = Pets.ownerId eq Owners.id)\n    .innerJoin(Cities, on = Owners.cityId eq Cities.id)\n    .select(Pets.name, Owners.lastName, Cities.name)\n    .whereWithConditions {\n        it += Owners.cityId eq filter.cityId\n        if (filter.byDate) it += Pets.birthDate greaterEq filter.minBirthDate\n        if (filter.byType) it += Pets.typeId eq filter.typeId\n    }\n    .map { PetRow(it[Pets.name]!!, it[Owners.lastName]!!, it[Cities.name]!!) }"
      ],
      "keyset": [
        "fun keyset(cursor: Long) = database.sequenceOf(Pets)\n    .filter { it.id greater cursor }\n    .sortedBy { it.id }\n    .take(Dataset.PAGE_SIZE)\n    .toList()"
      ],
      "objectGraph": [
        "fun objectGraph(cityId: Long) = database.from(Owners)\n    .innerJoin(Cities, on = Owners.cityId eq Cities.id)\n    .innerJoin(Pets, on = Pets.ownerId eq Owners.id)\n    .select()\n    .where { Owners.cityId eq cityId }\n    .orderBy(Owners.id.asc())\n    .map { Pets.createEntity(it) }\n    .groupBy { it.owner.id }\n    .map { (_, pets) -> OwnerWithPets(pets.first().owner, pets) }"
      ],
      "updateById": [
        "fun updateById(id: Long) = database.useTransaction {\n    val owner = database.sequenceOf(Owners, withReferences = false).find { it.id eq id }!!\n    val telephone = Params.toggleTelephone(owner.telephone)\n    owner.telephone = telephone\n    owner.flushChanges()\n    telephone\n}"
      ],
      "batchInsert": [
        "fun batchInsert(base: Int) = database.useTransaction {\n    database.bulkInsertReturning(Visits, Visits.id) {\n        for (i in 0 until Dataset.BATCH_SIZE) {\n            item {\n                set(it.petId, Params.petIdForBatch(base, i))\n                set(it.visitDate, Dataset.visitDate(base + i))\n                set(it.description, Dataset.visitDescription(base + i))\n            }\n        }\n    }.filterNotNull()\n}"
      ],
      "multiStatement": [
        "fun multiStatement(pid: Long) = database.useTransaction {\n    val visit = Visit {\n        petId = pid\n        visitDate = Dataset.visitDate(pid)\n        description = Dataset.visitDescription(pid)\n    }\n    database.sequenceOf(Visits).add(visit)\n    visit.description = \"${visit.description} (rechecked)\"\n    visit.flushChanges()\n    visit.id\n}"
      ],
      "graphInsert": [
        "fun graphInsert(graphs: List<Params.GraphInsert>) = database.useTransaction {\n    val ownerIds = database.bulkInsertReturning(Owners, Owners.id) {\n        for (graph in graphs) {\n            item {\n                set(it.firstName, Dataset.firstName(graph.seed))\n                set(it.lastName, Dataset.lastName(graph.seed))\n                set(it.address, Dataset.address(graph.seed))\n                set(it.telephone, Dataset.telephone(graph.seed))\n                set(it.cityId, graph.cityId)\n            }\n        }\n    }.filterNotNull()\n    val petIds = database.bulkInsertReturning(Pets, Pets.id) {\n        graphs.forEachIndexed { i, graph ->\n            item {\n                set(it.name, Dataset.petName(graph.seed))\n                set(it.birthDate, Dataset.petBirthDate(graph.seed))\n                set(it.typeId, graph.typeId)\n                set(it.ownerId, ownerIds[i])\n            }\n        }\n    }.filterNotNull()\n    database.bulkInsertReturning(Visits, Visits.id) {\n        graphs.forEachIndexed { i, graph ->\n            item {\n                set(it.petId, petIds[i])\n                set(it.visitDate, Dataset.visitDate(graph.seed))\n                set(it.description, Dataset.visitDescription(graph.seed))\n            }\n        }\n    }.filterNotNull()\n}"
      ]
    },
    "total": 96
  },
  "jimmer": {
    "file": "JimmerBenchmark.java",
    "language": "java",
    "href": "https://github.com/storm-orm/storm-benchmarks/blob/main/bench-jimmer/src/jmh/java/st/orm/benchmarks/jimmer/JimmerBenchmark.java",
    "sources": {
      "singleRowById": [
        "Visit singleRowById(long id) {\n    return sqlClient.findById(Visit.class, id);\n}"
      ],
      "joinWithMapping": [
        "List<Pet> joinWithMapping(long base, int rows) {\n    PetTable table = PetTable.$;\n    return sqlClient.createQuery(table)\n            .where(table.id().gt(base))\n            .where(table.id().le(base + rows))\n            .select(table.fetch(PET_WITH_OWNER))\n            .execute();\n}",
        "private static final Fetcher<Pet> PET_WITH_OWNER = Fetchers.PET_FETCHER\n        .allScalarFields()\n        .owner(ReferenceFetchType.JOIN_ALWAYS, Fetchers.OWNER_FETCHER\n                .allScalarFields()\n                .city(ReferenceFetchType.JOIN_ALWAYS, Fetchers.CITY_FETCHER.allScalarFields()));"
      ],
      "selectedColumns": [
        "List<Tuple3<String, String, String>> selectedColumns(long cityId) {\n    PetTable table = PetTable.$;\n    return sqlClient.createQuery(table)\n            .where(table.owner().city().id().eq(cityId))\n            .select(table.name(), table.owner().lastName(), table.owner().city().name())\n            .execute();\n}"
      ],
      "dynamic": [
        "List<Tuple3<String, String, String>> dynamic(Params.DynamicFilter filter) {\n    PetTable table = PetTable.$;\n    return sqlClient.createQuery(table)\n            .where(table.owner().city().id().eq(filter.cityId()))\n            .where(filter.byDate() ? table.birthDate().ge(filter.minBirthDate()) : null)\n            .where(filter.byType() ? table.type().id().eq(filter.typeId()) : null)\n            .select(table.name(), table.owner().lastName(), table.owner().city().name())\n            .execute();\n}"
      ],
      "keyset": [
        "List<Pet> keyset(long cursor) {\n    PetTable table = PetTable.$;\n    return sqlClient.createQuery(table)\n            .where(table.id().gt(cursor))\n            .orderBy(table.id().asc())\n            .select(table.fetch(PET_WITH_OWNER))\n            .limit(Dataset.PAGE_SIZE)\n            .execute();\n}",
        "private static final Fetcher<Pet> PET_WITH_OWNER = Fetchers.PET_FETCHER\n        .allScalarFields()\n        .owner(ReferenceFetchType.JOIN_ALWAYS, Fetchers.OWNER_FETCHER\n                .allScalarFields()\n                .city(ReferenceFetchType.JOIN_ALWAYS, Fetchers.CITY_FETCHER.allScalarFields()));"
      ],
      "objectGraph": [
        "List<Owner> objectGraph(long cityId) {\n    OwnerTable table = OwnerTable.$;\n    return sqlClient.createQuery(table)\n            .where(table.city().id().eq(cityId))\n            .orderBy(table.id().asc())\n            .select(table.fetch(\n                    Fetchers.OWNER_FETCHER\n                            .allScalarFields()\n                            .city(ReferenceFetchType.JOIN_ALWAYS, Fetchers.CITY_FETCHER.allScalarFields())\n                            .pets(Fetchers.PET_FETCHER.allScalarFields())))\n            .execute();\n}"
      ],
      "updateById": [
        "Owner updateById(long id) {\n    return sqlClient.transaction(() -> {\n        Owner owner = sqlClient.findById(Owner.class, id);\n        return sqlClient.saveCommand(Immutables.createOwner(draft -> {\n            draft.setId(id);\n            draft.setTelephone(Params.toggleTelephone(owner.telephone()));\n        })).setMode(SaveMode.UPDATE_ONLY).execute().getModifiedEntity();\n    });\n}"
      ],
      "batchInsert": [
        "List<Long> batchInsert(int base) {\n    List<Visit> visits = new ArrayList<>(Dataset.BATCH_SIZE);\n    for (int i = 0; i < Dataset.BATCH_SIZE; i++) {\n        int index = base + i;\n        long petId = Params.petIdForBatch(base, i);\n        visits.add(Immutables.createVisit(draft -> {\n            draft.setPet(ImmutableObjects.makeIdOnly(Pet.class, petId));\n            draft.setVisitDate(Dataset.visitDate(index));\n            draft.setDescription(Dataset.visitDescription(index));\n        }));\n    }\n    return sqlClient.transaction(() -> insertReturningIds(visits));\n}",
        "private List<Long> insertReturningIds(List<Visit> visits) {\n    return sqlClient.saveEntitiesCommand(visits)\n            .setMode(SaveMode.INSERT_ONLY)\n            .setAssociatedModeAll(AssociatedSaveMode.APPEND)\n            .execute()\n            .getItems().stream().map(item -> item.getModifiedEntity().id()).toList();\n}"
      ],
      "multiStatement": [
        "Long multiStatement(long petId) {\n    return sqlClient.transaction(() -> {\n        Visit visit = sqlClient.saveCommand(Immutables.createVisit(draft -> {\n            draft.setPet(ImmutableObjects.makeIdOnly(Pet.class, petId));\n            draft.setVisitDate(Dataset.visitDate(petId));\n            draft.setDescription(Dataset.visitDescription(petId));\n        })).setMode(SaveMode.INSERT_ONLY).execute().getModifiedEntity();\n        sqlClient.saveCommand(Immutables.createVisit(draft -> {\n            draft.setId(visit.id());\n            draft.setDescription(visit.description() + \" (rechecked)\");\n        })).setMode(SaveMode.UPDATE_ONLY).execute();\n        return visit.id();\n    });\n}"
      ],
      "graphInsert": [
        "List<Long> graphInsert(List<Params.GraphInsert> graphs) {\n    List<Visit> visits = new ArrayList<>(Dataset.GRAPH_SIZE);\n    for (Params.GraphInsert graph : graphs) {\n        int seed = graph.seed();\n        Owner owner = Immutables.createOwner(draft -> {\n            draft.setFirstName(Dataset.firstName(seed));\n            draft.setLastName(Dataset.lastName(seed));\n            draft.setAddress(Dataset.address(seed));\n            draft.setTelephone(Dataset.telephone(seed));\n            draft.setCity(ImmutableObjects.makeIdOnly(City.class, graph.cityId()));\n        });\n        Pet pet = Immutables.createPet(draft -> {\n            draft.setName(Dataset.petName(seed));\n            draft.setBirthDate(Dataset.petBirthDate(seed));\n            draft.setType(ImmutableObjects.makeIdOnly(PetType.class, graph.typeId()));\n            draft.setOwner(owner);\n        });\n        visits.add(Immutables.createVisit(draft -> {\n            draft.setPet(pet);\n            draft.setVisitDate(Dataset.visitDate(seed));\n            draft.setDescription(Dataset.visitDescription(seed));\n        }));\n    }\n    return sqlClient.transaction(() -> insertReturningIds(visits));\n}",
        "private List<Long> insertReturningIds(List<Visit> visits) {\n    return sqlClient.saveEntitiesCommand(visits)\n            .setMode(SaveMode.INSERT_ONLY)\n            .setAssociatedModeAll(AssociatedSaveMode.APPEND)\n            .execute()\n            .getItems().stream().map(item -> item.getModifiedEntity().id()).toList();\n}"
      ]
    },
    "total": 121
  },
  "jdbc": {
    "file": "JdbcBenchmark.java",
    "language": "java",
    "href": "https://github.com/storm-orm/storm-benchmarks/blob/main/bench-jdbc/src/jmh/java/st/orm/benchmarks/jdbc/JdbcBenchmark.java",
    "sources": {
      "singleRowById": [
        "Visit singleRowById(long id) throws SQLException {\n    try (Connection connection = dataSource.getConnection();\n         PreparedStatement statement = connection.prepareStatement(\n                 \"SELECT id, pet_id, visit_date, description FROM visit WHERE id = ?\")) {\n        statement.setLong(1, id);\n        try (ResultSet resultSet = statement.executeQuery()) {\n            if (!resultSet.next()) {\n                throw new IllegalStateException(\"visit \" + id + \" not found\");\n            }\n            return new Visit(\n                    resultSet.getLong(1),\n                    resultSet.getLong(2),\n                    resultSet.getObject(3, LocalDate.class),\n                    resultSet.getString(4));\n        }\n    }\n}"
      ],
      "joinWithMapping": [
        "List<Pet> joinWithMapping(long base, int rows) throws SQLException {\n    try (Connection connection = dataSource.getConnection();\n         PreparedStatement statement = connection.prepareStatement(\"\"\"\n                 SELECT p.id, p.name, p.birth_date, p.type_id,\n                        o.id, o.first_name, o.last_name, o.address, o.telephone,\n                        c.id, c.name\n                 FROM pet p\n                 JOIN owner o ON p.owner_id = o.id\n                 JOIN city c ON o.city_id = c.id\n                 WHERE p.id > ? AND p.id <= ?\"\"\")) {\n        statement.setLong(1, base);\n        statement.setLong(2, base + rows);\n        try (ResultSet resultSet = statement.executeQuery()) {\n            List<Pet> pets = new ArrayList<>(rows);\n            while (resultSet.next()) {\n                pets.add(mapPet(resultSet));\n            }\n            return pets;\n        }\n    }\n}",
        "private static Pet mapPet(ResultSet resultSet) throws SQLException {\n    City city = new City(resultSet.getLong(10), resultSet.getString(11));\n    Owner owner = new Owner(\n            resultSet.getLong(5),\n            resultSet.getString(6),\n            resultSet.getString(7),\n            resultSet.getString(8),\n            resultSet.getString(9),\n            city);\n    return new Pet(\n            resultSet.getLong(1),\n            resultSet.getString(2),\n            resultSet.getObject(3, LocalDate.class),\n            resultSet.getLong(4),\n            owner);\n}"
      ],
      "selectedColumns": [
        "List<PetRow> selectedColumns(long cityId) throws SQLException {\n    try (Connection connection = dataSource.getConnection();\n         PreparedStatement statement = connection.prepareStatement(\"\"\"\n                 SELECT p.name, o.last_name, c.name\n                 FROM pet p\n                 JOIN owner o ON p.owner_id = o.id\n                 JOIN city c ON o.city_id = c.id\n                 WHERE o.city_id = ?\"\"\")) {\n        statement.setLong(1, cityId);\n        try (ResultSet resultSet = statement.executeQuery()) {\n            List<PetRow> rows = new ArrayList<>();\n            while (resultSet.next()) {\n                rows.add(new PetRow(resultSet.getString(1), resultSet.getString(2), resultSet.getString(3)));\n            }\n            return rows;\n        }\n    }\n}"
      ],
      "dynamic": [
        "List<PetRow> dynamic(Params.DynamicFilter filter) throws SQLException {\n    StringBuilder sql = new StringBuilder(\"\"\"\n            SELECT p.name, o.last_name, c.name\n            FROM pet p\n            JOIN owner o ON p.owner_id = o.id\n            JOIN city c ON o.city_id = c.id\n            WHERE o.city_id = ?\"\"\");\n    if (filter.byDate()) {\n        sql.append(\" AND p.birth_date >= ?\");\n    }\n    if (filter.byType()) {\n        sql.append(\" AND p.type_id = ?\");\n    }\n    try (Connection connection = dataSource.getConnection();\n         PreparedStatement statement = connection.prepareStatement(sql.toString())) {\n        int index = 1;\n        statement.setLong(index++, filter.cityId());\n        if (filter.byDate()) {\n            statement.setObject(index++, filter.minBirthDate());\n        }\n        if (filter.byType()) {\n            statement.setLong(index, filter.typeId());\n        }\n        try (ResultSet resultSet = statement.executeQuery()) {\n            List<PetRow> rows = new ArrayList<>();\n            while (resultSet.next()) {\n                rows.add(new PetRow(resultSet.getString(1), resultSet.getString(2), resultSet.getString(3)));\n            }\n            return rows;\n        }\n    }\n}"
      ],
      "keyset": [
        "List<Pet> keyset(long cursor) throws SQLException {\n    try (Connection connection = dataSource.getConnection();\n         PreparedStatement statement = connection.prepareStatement(\"\"\"\n                 SELECT p.id, p.name, p.birth_date, p.type_id,\n                        o.id, o.first_name, o.last_name, o.address, o.telephone,\n                        c.id, c.name\n                 FROM pet p\n                 JOIN owner o ON p.owner_id = o.id\n                 JOIN city c ON o.city_id = c.id\n                 WHERE p.id > ?\n                 ORDER BY p.id\n                 LIMIT %d\"\"\".formatted(Dataset.PAGE_SIZE))) {\n        statement.setLong(1, cursor);\n        try (ResultSet resultSet = statement.executeQuery()) {\n            List<Pet> pets = new ArrayList<>(Dataset.PAGE_SIZE);\n            while (resultSet.next()) {\n                pets.add(mapPet(resultSet));\n            }\n            return pets;\n        }\n    }\n}",
        "private static Pet mapPet(ResultSet resultSet) throws SQLException {\n    City city = new City(resultSet.getLong(10), resultSet.getString(11));\n    Owner owner = new Owner(\n            resultSet.getLong(5),\n            resultSet.getString(6),\n            resultSet.getString(7),\n            resultSet.getString(8),\n            resultSet.getString(9),\n            city);\n    return new Pet(\n            resultSet.getLong(1),\n            resultSet.getString(2),\n            resultSet.getObject(3, LocalDate.class),\n            resultSet.getLong(4),\n            owner);\n}"
      ],
      "objectGraph": [
        "List<OwnerWithPets> objectGraph(long cityId) throws SQLException {\n    try (Connection connection = dataSource.getConnection()) {\n        Map<Long, OwnerWithPets> owners = new LinkedHashMap<>();\n        try (PreparedStatement statement = connection.prepareStatement(\"\"\"\n                SELECT o.id, o.first_name, o.last_name, o.address, o.telephone,\n                       c.id, c.name\n                FROM owner o\n                JOIN city c ON o.city_id = c.id\n                WHERE o.city_id = ?\n                ORDER BY o.id\"\"\")) {\n            statement.setLong(1, cityId);\n            try (ResultSet resultSet = statement.executeQuery()) {\n                while (resultSet.next()) {\n                    Owner owner = new Owner(\n                            resultSet.getLong(1),\n                            resultSet.getString(2),\n                            resultSet.getString(3),\n                            resultSet.getString(4),\n                            resultSet.getString(5),\n                            new City(resultSet.getLong(6), resultSet.getString(7)));\n                    owners.put(owner.id(), new OwnerWithPets(owner, new ArrayList<>()));\n                }\n            }\n        }\n        try (PreparedStatement statement = connection.prepareStatement(\"\"\"\n                SELECT id, name, birth_date, type_id, owner_id\n                FROM pet\n                WHERE owner_id = ANY (?)\n                ORDER BY id\"\"\")) {\n            statement.setArray(1, connection.createArrayOf(\"bigint\", owners.keySet().toArray()));\n            try (ResultSet resultSet = statement.executeQuery()) {\n                while (resultSet.next()) {\n                    OwnerWithPets graph = owners.get(resultSet.getLong(5));\n                    graph.pets().add(new Pet(\n                            resultSet.getLong(1),\n                            resultSet.getString(2),\n                            resultSet.getObject(3, LocalDate.class),\n                            resultSet.getLong(4),\n                            graph.owner()));\n                }\n            }\n        }\n        return new ArrayList<>(owners.values());\n    }\n}"
      ],
      "updateById": [
        "Owner updateById(long id) throws SQLException {\n    try (Connection connection = dataSource.getConnection()) {\n        connection.setAutoCommit(false);\n        try {\n            Owner owner;\n            String telephone;\n            try (PreparedStatement statement = connection.prepareStatement(\n                    \"SELECT id, first_name, last_name, address, telephone FROM owner WHERE id = ?\")) {\n                statement.setLong(1, id);\n                try (ResultSet resultSet = statement.executeQuery()) {\n                    if (!resultSet.next()) {\n                        throw new IllegalStateException(\"owner \" + id + \" not found\");\n                    }\n                    telephone = Params.toggleTelephone(resultSet.getString(5));\n                    owner = new Owner(\n                            resultSet.getLong(1),\n                            resultSet.getString(2),\n                            resultSet.getString(3),\n                            resultSet.getString(4),\n                            telephone,\n                            null);\n                }\n            }\n            try (PreparedStatement statement = connection.prepareStatement(\n                    \"UPDATE owner SET telephone = ? WHERE id = ?\")) {\n                statement.setString(1, telephone);\n                statement.setLong(2, id);\n                statement.executeUpdate();\n            }\n            connection.commit();\n            return owner;\n        } catch (SQLException e) {\n            connection.rollback();\n            throw e;\n        } finally {\n            connection.setAutoCommit(true);\n        }\n    }\n}"
      ],
      "batchInsert": [
        "List<Long> batchInsert(int batchBase) throws SQLException {\n    try (Connection connection = dataSource.getConnection()) {\n        connection.setAutoCommit(false);\n        try {\n            List<Long> ids = multiRowInsertReturningKeys(connection, \"visit\",\n                    \"pet_id, visit_date, description\", 3, Dataset.BATCH_SIZE,\n                    (statement, base, index) -> {\n                        statement.setLong(base + 1, Params.petIdForBatch(batchBase, index));\n                        statement.setObject(base + 2, Dataset.visitDate(batchBase + index));\n                        statement.setString(base + 3, Dataset.visitDescription(batchBase + index));\n                    });\n            connection.commit();\n            return ids;\n        } catch (SQLException e) {\n            connection.rollback();\n            throw e;\n        } finally {\n            connection.setAutoCommit(true);\n        }\n    }\n}",
        "private interface RowBinder {\n    void bind(PreparedStatement statement, int base, int index) throws SQLException;\n}\n\nprivate static List<Long> multiRowInsertReturningKeys(Connection connection, String table, String columns,\n        int columnCount, int rowCount, RowBinder binder) throws SQLException {\n    String tuple = \"(\" + \"?, \".repeat(columnCount - 1) + \"?)\";\n    StringBuilder sql = new StringBuilder(\"INSERT INTO \").append(table).append(\" (\").append(columns).append(\") VALUES \");\n    for (int i = 0; i < rowCount; i++) {\n        sql.append(i == 0 ? tuple : \", \" + tuple);\n    }\n    sql.append(\" RETURNING id\");\n    try (PreparedStatement statement = connection.prepareStatement(sql.toString())) {\n        for (int i = 0; i < rowCount; i++) {\n            binder.bind(statement, i * columnCount, i);\n        }\n        List<Long> ids = new ArrayList<>(rowCount);\n        try (ResultSet keys = statement.executeQuery()) {\n            while (keys.next()) {\n                ids.add(keys.getLong(1));\n            }\n        }\n        return ids;\n    }\n}"
      ],
      "multiStatement": [
        "Long multiStatement(long petId) throws SQLException {\n    String description = Dataset.visitDescription(petId);\n    try (Connection connection = dataSource.getConnection()) {\n        connection.setAutoCommit(false);\n        try {\n            long id;\n            try (PreparedStatement insert = connection.prepareStatement(\n                    \"INSERT INTO visit (pet_id, visit_date, description) VALUES (?, ?, ?)\",\n                    Statement.RETURN_GENERATED_KEYS)) {\n                insert.setLong(1, petId);\n                insert.setObject(2, Dataset.visitDate(petId));\n                insert.setString(3, description);\n                insert.executeUpdate();\n                try (ResultSet keys = insert.getGeneratedKeys()) {\n                    keys.next();\n                    id = keys.getLong(1);\n                }\n            }\n            try (PreparedStatement update = connection.prepareStatement(\n                    \"UPDATE visit SET description = ? WHERE id = ?\")) {\n                update.setString(1, description + \" (rechecked)\");\n                update.setLong(2, id);\n                update.executeUpdate();\n            }\n            connection.commit();\n            return id;\n        } catch (SQLException e) {\n            connection.rollback();\n            throw e;\n        } finally {\n            connection.setAutoCommit(true);\n        }\n    }\n}"
      ],
      "graphInsert": [
        "List<Long> graphInsert(List<Params.GraphInsert> graphs) throws SQLException {\n    try (Connection connection = dataSource.getConnection()) {\n        connection.setAutoCommit(false);\n        try {\n            List<Long> ownerIds = multiRowInsertReturningKeys(connection, \"owner\",\n                    \"first_name, last_name, address, telephone, city_id\", 5, graphs.size(),\n                    (statement, base, index) -> {\n                        Params.GraphInsert graph = graphs.get(index);\n                        statement.setString(base + 1, Dataset.firstName(graph.seed()));\n                        statement.setString(base + 2, Dataset.lastName(graph.seed()));\n                        statement.setString(base + 3, Dataset.address(graph.seed()));\n                        statement.setString(base + 4, Dataset.telephone(graph.seed()));\n                        statement.setLong(base + 5, graph.cityId());\n                    });\n            List<Long> petIds = multiRowInsertReturningKeys(connection, \"pet\",\n                    \"name, birth_date, type_id, owner_id\", 4, graphs.size(),\n                    (statement, base, index) -> {\n                        Params.GraphInsert graph = graphs.get(index);\n                        statement.setString(base + 1, Dataset.petName(graph.seed()));\n                        statement.setObject(base + 2, Dataset.petBirthDate(graph.seed()));\n                        statement.setLong(base + 3, graph.typeId());\n                        statement.setLong(base + 4, ownerIds.get(index));\n                    });\n            List<Long> visitIds = multiRowInsertReturningKeys(connection, \"visit\",\n                    \"pet_id, visit_date, description\", 3, graphs.size(),\n                    (statement, base, index) -> {\n                        Params.GraphInsert graph = graphs.get(index);\n                        statement.setLong(base + 1, petIds.get(index));\n                        statement.setObject(base + 2, Dataset.visitDate(graph.seed()));\n                        statement.setString(base + 3, Dataset.visitDescription(graph.seed()));\n                    });\n            connection.commit();\n            return visitIds;\n        } catch (SQLException e) {\n            connection.rollback();\n            throw e;\n        } finally {\n            connection.setAutoCommit(true);\n        }\n    }\n}",
        "private interface RowBinder {\n    void bind(PreparedStatement statement, int base, int index) throws SQLException;\n}\n\nprivate static List<Long> multiRowInsertReturningKeys(Connection connection, String table, String columns,\n        int columnCount, int rowCount, RowBinder binder) throws SQLException {\n    String tuple = \"(\" + \"?, \".repeat(columnCount - 1) + \"?)\";\n    StringBuilder sql = new StringBuilder(\"INSERT INTO \").append(table).append(\" (\").append(columns).append(\") VALUES \");\n    for (int i = 0; i < rowCount; i++) {\n        sql.append(i == 0 ? tuple : \", \" + tuple);\n    }\n    sql.append(\" RETURNING id\");\n    try (PreparedStatement statement = connection.prepareStatement(sql.toString())) {\n        for (int i = 0; i < rowCount; i++) {\n            binder.bind(statement, i * columnCount, i);\n        }\n        List<Long> ids = new ArrayList<>(rowCount);\n        try (ResultSet keys = statement.executeQuery()) {\n            while (keys.next()) {\n                ids.add(keys.getLong(1));\n            }\n        }\n        return ids;\n    }\n}"
      ]
    },
    "total": 330
  },
  "hibernateKotlin": {
    "file": "HibernateQueries.kt",
    "language": "kotlin",
    "href": "https://github.com/storm-orm/storm-benchmarks/blob/main/kotlin-forms/src/main/kotlin/st/orm/benchmarks/forms/hibernate/HibernateQueries.kt",
    "sources": {
      "singleRowById": [
        "fun singleRowById(id: Long) =\n    sessionFactory.fromSession { session -> session.find(Visit::class.java, id) }"
      ],
      "joinWithMapping": [
        "fun joinWithMapping(base: Long, rows: Int) = sessionFactory.fromSession { session ->\n    session.createSelectionQuery(\n        \"from Pet p join fetch p.owner o join fetch o.city where p.id > :base and p.id <= :top\",\n        Pet::class.java,\n    )\n        .setParameter(\"base\", base)\n        .setParameter(\"top\", base + rows)\n        .resultList\n}"
      ],
      "selectedColumns": [
        "fun selectedColumns(cityId: Long) = sessionFactory.fromSession { session ->\n    session.createSelectionQuery(\n        \"select p.name, o.lastName, c.name from Pet p join p.owner o join o.city c where c.id = :cityId\",\n        PetRow::class.java,\n    )\n        .setParameter(\"cityId\", cityId)\n        .resultList\n}"
      ],
      "dynamic": [
        "fun dynamic(filter: Params.DynamicFilter): List<PetRow> {\n    val hql = buildString {\n        append(\"select p.name, o.lastName, c.name from Pet p join p.owner o join o.city c where o.city.id = :cityId\")\n        if (filter.byDate) append(\" and p.birthDate >= :minDate\")\n        if (filter.byType) append(\" and p.type.id = :typeId\")\n    }\n    return sessionFactory.fromSession { session ->\n        val query = session.createSelectionQuery(hql, PetRow::class.java)\n            .setParameter(\"cityId\", filter.cityId)\n        if (filter.byDate) query.setParameter(\"minDate\", filter.minBirthDate)\n        if (filter.byType) query.setParameter(\"typeId\", filter.typeId)\n        query.resultList\n    }\n}"
      ],
      "keyset": [
        "fun keyset(cursor: Long) = sessionFactory.fromSession { session ->\n    session.createSelectionQuery(\n        \"from Pet p join fetch p.owner o join fetch o.city where p.id > :cursor order by p.id limit ${Dataset.PAGE_SIZE}\",\n        Pet::class.java,\n    )\n        .setParameter(\"cursor\", cursor)\n        .resultList\n}"
      ],
      "objectGraph": [
        "fun objectGraph(cityId: Long) = sessionFactory.fromSession { session ->\n    session.createSelectionQuery(\n        \"from Owner o join fetch o.pets join fetch o.city where o.city.id = :cityId order by o.id\",\n        Owner::class.java,\n    )\n        .setParameter(\"cityId\", cityId)\n        .resultList\n}"
      ],
      "updateById": [
        "fun updateById(id: Long) = sessionFactory.fromTransaction { session ->\n    session.find(Owner::class.java, id).apply {\n        telephone = Params.toggleTelephone(telephone)\n    }\n}"
      ],
      "batchInsert": [
        "fun batchInsert(base: Int) = sessionFactory.fromTransaction { session ->\n    val visits = List(Dataset.BATCH_SIZE) { i ->\n        val pet = session.getReference(Pet::class.java, Params.petIdForBatch(base, i))\n        Visit(pet, Dataset.visitDate(base + i), Dataset.visitDescription(base + i))\n    }\n    visits.forEach { session.persist(it) }\n    session.flush()\n    visits.map { it.id!! }\n}"
      ],
      "multiStatement": [
        "fun multiStatement(petId: Long) = sessionFactory.fromTransaction { session ->\n    val pet = session.getReference(Pet::class.java, petId)\n    val visit = Visit(pet, Dataset.visitDate(petId), Dataset.visitDescription(petId))\n    session.persist(visit)\n    session.flush()\n    visit.description += \" (rechecked)\"\n    visit.id!!\n}"
      ],
      "graphInsert": [
        "fun graphInsert(graphs: List<Params.GraphInsert>) = sessionFactory.fromTransaction { session ->\n    val visits = graphs.map { graph ->\n        val seed = graph.seed\n        val owner = Owner(\n            Dataset.firstName(seed), Dataset.lastName(seed), Dataset.address(seed), Dataset.telephone(seed),\n            session.getReference(City::class.java, graph.cityId),\n        )\n        val pet = Pet(\n            Dataset.petName(seed), Dataset.petBirthDate(seed),\n            session.getReference(PetType::class.java, graph.typeId), owner,\n        )\n        owner.pets.add(pet)\n        val visit = Visit(pet, Dataset.visitDate(seed), Dataset.visitDescription(seed))\n        pet.visits.add(visit)\n        session.persist(owner)\n        visit\n    }\n    session.flush()\n    visits.map { it.id!! }\n}"
      ]
    },
    "total": 91
  },
  "jooqKotlin": {
    "file": "JooqQueries.kt",
    "language": "kotlin",
    "href": "https://github.com/storm-orm/storm-benchmarks/blob/main/kotlin-forms/src/main/kotlin/st/orm/benchmarks/forms/jooq/JooqQueries.kt",
    "sources": {
      "singleRowById": [
        "fun singleRowById(id: Long) = ctx.select(VISIT.ID, VISIT.PET_ID, VISIT.VISIT_DATE, VISIT.DESCRIPTION)\n    .from(VISIT)\n    .where(VISIT.ID.eq(id))\n    .fetchOne(mapping(::Visit))!!"
      ],
      "joinWithMapping": [
        "fun joinWithMapping(base: Long, rows: Int) = ctx.select(\n    PET.ID, PET.NAME, PET.BIRTH_DATE, PET.TYPE_ID,\n    row(\n        OWNER.ID, OWNER.FIRST_NAME, OWNER.LAST_NAME, OWNER.ADDRESS, OWNER.TELEPHONE,\n        row(CITY.ID, CITY.NAME).mapping(::City),\n    ).mapping(::Owner),\n)\n    .from(PET)\n    .join(OWNER).on(PET.OWNER_ID.eq(OWNER.ID))\n    .join(CITY).on(OWNER.CITY_ID.eq(CITY.ID))\n    .where(PET.ID.gt(base).and(PET.ID.le(base + rows)))\n    .fetch(mapping(::Pet))"
      ],
      "selectedColumns": [
        "fun selectedColumns(cityId: Long) = ctx.select(PET.NAME, OWNER.LAST_NAME, CITY.NAME)\n    .from(PET)\n    .join(OWNER).on(PET.OWNER_ID.eq(OWNER.ID))\n    .join(CITY).on(OWNER.CITY_ID.eq(CITY.ID))\n    .where(OWNER.CITY_ID.eq(cityId))\n    .fetch(mapping(::PetRow))"
      ],
      "dynamic": [
        "fun dynamic(filter: Params.DynamicFilter): List<PetRow> {\n    var condition = OWNER.CITY_ID.eq(filter.cityId)\n    if (filter.byDate) condition = condition.and(PET.BIRTH_DATE.ge(filter.minBirthDate))\n    if (filter.byType) condition = condition.and(PET.TYPE_ID.eq(filter.typeId))\n    return ctx.select(PET.NAME, OWNER.LAST_NAME, CITY.NAME)\n        .from(PET)\n        .join(OWNER).on(PET.OWNER_ID.eq(OWNER.ID))\n        .join(CITY).on(OWNER.CITY_ID.eq(CITY.ID))\n        .where(condition)\n        .fetch(mapping(::PetRow))\n}"
      ],
      "keyset": [
        "fun keyset(cursor: Long) = ctx.select(\n    PET.ID, PET.NAME, PET.BIRTH_DATE, PET.TYPE_ID,\n    row(\n        OWNER.ID, OWNER.FIRST_NAME, OWNER.LAST_NAME, OWNER.ADDRESS, OWNER.TELEPHONE,\n        row(CITY.ID, CITY.NAME).mapping(::City),\n    ).mapping(::Owner),\n)\n    .from(PET)\n    .join(OWNER).on(PET.OWNER_ID.eq(OWNER.ID))\n    .join(CITY).on(OWNER.CITY_ID.eq(CITY.ID))\n    .orderBy(PET.ID)\n    .seek(cursor)\n    .limit(inline(Dataset.PAGE_SIZE))\n    .fetch(mapping(::Pet))"
      ],
      "objectGraph": [
        "fun objectGraph(cityId: Long) = ctx.select(\n    OWNER.ID, OWNER.FIRST_NAME, OWNER.LAST_NAME, OWNER.ADDRESS, OWNER.TELEPHONE,\n    CITY.ID, CITY.NAME,\n    multiset(\n        select(PET.ID, PET.NAME, PET.BIRTH_DATE, PET.TYPE_ID)\n            .from(PET)\n            .where(PET.OWNER_ID.eq(OWNER.ID)),\n    ),\n)\n    .from(OWNER)\n    .join(CITY).on(OWNER.CITY_ID.eq(CITY.ID))\n    .where(OWNER.CITY_ID.eq(cityId))\n    .orderBy(OWNER.ID)\n    .fetch { (id, firstName, lastName, address, telephone, ownerCityId, cityName, pets) ->\n        val owner = Owner(id, firstName, lastName, address, telephone, City(ownerCityId, cityName))\n        OwnerWithPets(owner, pets.map { (id, name, birthDate, typeId) -> Pet(id, name, birthDate, typeId, owner) })\n    }"
      ],
      "updateById": [
        "fun updateById(id: Long) = ctx.transactionResult { transaction ->\n    val owner = transaction.dsl().fetchOne(OWNER, OWNER.ID.eq(id))!!\n    owner.telephone = Params.toggleTelephone(owner.telephone)\n    owner.store()\n    owner.id\n}"
      ],
      "batchInsert": [
        "fun batchInsert(base: Int) = ctx.transactionResult { transaction ->\n    val rows = (0 until Dataset.BATCH_SIZE).map { i ->\n        row(Params.petIdForBatch(base, i), Dataset.visitDate(base + i), Dataset.visitDescription(base + i))\n    }\n    transaction.dsl().insertInto(VISIT, VISIT.PET_ID, VISIT.VISIT_DATE, VISIT.DESCRIPTION)\n        .valuesOfRows(rows)\n        .returning(VISIT.ID)\n        .fetch(VISIT.ID)\n}"
      ],
      "multiStatement": [
        "fun multiStatement(petId: Long) = ctx.transactionResult { transaction ->\n    val description = Dataset.visitDescription(petId)\n    val dsl = transaction.dsl()\n    val id = dsl.insertInto(VISIT, VISIT.PET_ID, VISIT.VISIT_DATE, VISIT.DESCRIPTION)\n        .values(petId, Dataset.visitDate(petId), description)\n        .returning(VISIT.ID)\n        .fetchOne()!!\n        .id\n    dsl.update(VISIT)\n        .set(VISIT.DESCRIPTION, \"$description (rechecked)\")\n        .where(VISIT.ID.eq(id))\n        .execute()\n    id\n}"
      ],
      "graphInsert": [
        "fun graphInsert(graphs: List<Params.GraphInsert>) = ctx.transactionResult { transaction ->\n    val dsl = transaction.dsl()\n    val ownerIds = dsl.insertInto(\n        OWNER, OWNER.FIRST_NAME, OWNER.LAST_NAME, OWNER.ADDRESS, OWNER.TELEPHONE, OWNER.CITY_ID,\n    ).valuesOfRows(graphs.map { graph ->\n        row(\n            Dataset.firstName(graph.seed), Dataset.lastName(graph.seed),\n            Dataset.address(graph.seed), Dataset.telephone(graph.seed), graph.cityId,\n        )\n    }).returning(OWNER.ID).fetch(OWNER.ID)\n    val petIds = dsl.insertInto(PET, PET.NAME, PET.BIRTH_DATE, PET.TYPE_ID, PET.OWNER_ID)\n        .valuesOfRows(graphs.mapIndexed { i, graph ->\n            row(Dataset.petName(graph.seed), Dataset.petBirthDate(graph.seed), graph.typeId, ownerIds[i])\n        }).returning(PET.ID).fetch(PET.ID)\n    dsl.insertInto(VISIT, VISIT.PET_ID, VISIT.VISIT_DATE, VISIT.DESCRIPTION)\n        .valuesOfRows(graphs.mapIndexed { i, graph ->\n            row(petIds[i], Dataset.visitDate(graph.seed), Dataset.visitDescription(graph.seed))\n        }).returning(VISIT.ID).fetch(VISIT.ID)\n}"
      ]
    },
    "total": 112
  },
  "jimmerKotlin": {
    "file": "JimmerQueries.kt",
    "language": "kotlin",
    "href": "https://github.com/storm-orm/storm-benchmarks/blob/main/kotlin-forms/src/main/kotlin/st/orm/benchmarks/forms/jimmer/JimmerQueries.kt",
    "sources": {
      "singleRowById": [
        "fun singleRowById(id: Long) = sqlClient.findOneById(Visit::class, id)"
      ],
      "joinWithMapping": [
        "fun joinWithMapping(base: Long, rows: Int) = sqlClient.createQuery(Pet::class) {\n    where(table.id gt base)\n    where(table.id le base + rows)\n    select(table.fetch(petFetcher))\n}.execute()",
        "private val petFetcher = newFetcher(Pet::class).by {\n    allScalarFields()\n    owner(ReferenceFetchType.JOIN_ALWAYS) {\n        allScalarFields()\n        city(ReferenceFetchType.JOIN_ALWAYS) { allScalarFields() }\n    }\n}"
      ],
      "selectedColumns": [
        "fun selectedColumns(cityId: Long) = sqlClient.createQuery(Pet::class) {\n    where(table.owner.city.id eq cityId)\n    select(table.name, table.owner.lastName, table.owner.city.name)\n}.execute()"
      ],
      "dynamic": [
        "fun dynamic(filter: Params.DynamicFilter) =\n    sqlClient.createQuery(Pet::class) {\n        where(table.owner.city.id eq filter.cityId)\n        if (filter.byDate) where(table.birthDate ge filter.minBirthDate)\n        if (filter.byType) where(table.type.id eq filter.typeId)\n        select(table.name, table.owner.lastName, table.owner.city.name)\n    }.execute()"
      ],
      "keyset": [
        "fun keyset(cursor: Long) = sqlClient.createQuery(Pet::class) {\n    where(table.id gt cursor)\n    orderBy(table.id.asc())\n    select(table.fetch(petFetcher))\n}.limit(Dataset.PAGE_SIZE).execute()",
        "private val petFetcher = newFetcher(Pet::class).by {\n    allScalarFields()\n    owner(ReferenceFetchType.JOIN_ALWAYS) {\n        allScalarFields()\n        city(ReferenceFetchType.JOIN_ALWAYS) { allScalarFields() }\n    }\n}"
      ],
      "objectGraph": [
        "fun objectGraph(cityId: Long) = sqlClient.createQuery(Owner::class) {\n    where(table.city.id eq cityId)\n    orderBy(table.id.asc())\n    select(table.fetchBy {\n        allScalarFields()\n        city(ReferenceFetchType.JOIN_ALWAYS) { allScalarFields() }\n        pets { allScalarFields() }\n    })\n}.execute()"
      ],
      "updateById": [
        "fun updateById(id: Long) = sqlClient.transaction {\n    val owner = sqlClient.findOneById(Owner::class, id)\n    sqlClient.save(Owner {\n        this.id = id\n        telephone = Params.toggleTelephone(owner.telephone)\n    }, SaveMode.UPDATE_ONLY).modifiedEntity\n}"
      ],
      "batchInsert": [
        "fun batchInsert(base: Int) = sqlClient.transaction {\n    val visits = List(Dataset.BATCH_SIZE) { i ->\n        Visit {\n            pet = makeIdOnly(Pet::class, Params.petIdForBatch(base, i))\n            visitDate = Dataset.visitDate(base + i)\n            description = Dataset.visitDescription(base + i)\n        }\n    }\n    insertReturningIds(visits)\n}",
        "private fun insertReturningIds(visits: List<Visit>) =\n    sqlClient.saveEntities(visits, SaveMode.INSERT_ONLY, AssociatedSaveMode.APPEND)\n        .items.map { it.modifiedEntity.id }"
      ],
      "multiStatement": [
        "fun multiStatement(petId: Long) = sqlClient.transaction {\n    val visit = sqlClient.save(Visit {\n        pet = makeIdOnly(Pet::class, petId)\n        visitDate = Dataset.visitDate(petId)\n        description = Dataset.visitDescription(petId)\n    }, SaveMode.INSERT_ONLY).modifiedEntity\n    sqlClient.save(Visit {\n        id = visit.id\n        description = \"${visit.description} (rechecked)\"\n    }, SaveMode.UPDATE_ONLY)\n    visit.id\n}"
      ],
      "graphInsert": [
        "fun graphInsert(graphs: List<Params.GraphInsert>) = sqlClient.transaction {\n    val visits = graphs.map { graph ->\n        val seed = graph.seed\n        Visit {\n            pet = Pet {\n                name = Dataset.petName(seed)\n                birthDate = Dataset.petBirthDate(seed)\n                type = makeIdOnly(PetType::class, graph.typeId)\n                owner = Owner {\n                    firstName = Dataset.firstName(seed)\n                    lastName = Dataset.lastName(seed)\n                    address = Dataset.address(seed)\n                    telephone = Dataset.telephone(seed)\n                    city = makeIdOnly(City::class, graph.cityId)\n                }\n            }\n            visitDate = Dataset.visitDate(seed)\n            description = Dataset.visitDescription(seed)\n        }\n    }\n    insertReturningIds(visits)\n}",
        "private fun insertReturningIds(visits: List<Visit>) =\n    sqlClient.saveEntities(visits, SaveMode.INSERT_ONLY, AssociatedSaveMode.APPEND)\n        .items.map { it.modifiedEntity.id }"
      ]
    },
    "total": 92
  },
  "jdbcKotlin": {
    "file": "JdbcQueries.kt",
    "language": "kotlin",
    "href": "https://github.com/storm-orm/storm-benchmarks/blob/main/kotlin-forms/src/main/kotlin/st/orm/benchmarks/forms/jdbc/JdbcQueries.kt",
    "sources": {
      "singleRowById": [
        "fun singleRowById(id: Long) = dataSource.connection.use { connection ->\n    connection.prepareStatement(\"SELECT id, pet_id, visit_date, description FROM visit WHERE id = ?\").use { statement ->\n        statement.setLong(1, id)\n        statement.executeQuery().use { resultSet ->\n            check(resultSet.next()) { \"visit $id not found\" }\n            Visit(\n                resultSet.getLong(1),\n                resultSet.getLong(2),\n                resultSet.getObject(3, LocalDate::class.java),\n                resultSet.getString(4),\n            )\n        }\n    }\n}"
      ],
      "joinWithMapping": [
        "fun joinWithMapping(base: Long, rows: Int) = dataSource.connection.use { connection ->\n    connection.prepareStatement(\n        \"\"\"\n        SELECT p.id, p.name, p.birth_date, p.type_id,\n               o.id, o.first_name, o.last_name, o.address, o.telephone,\n               c.id, c.name\n        FROM pet p\n        JOIN owner o ON p.owner_id = o.id\n        JOIN city c ON o.city_id = c.id\n        WHERE p.id > ? AND p.id <= ?\n        \"\"\".trimIndent(),\n    ).use { statement ->\n        statement.setLong(1, base)\n        statement.setLong(2, base + rows)\n        statement.executeQuery().use { it.mapRows { toPet() } }\n    }\n}",
        "private inline fun <T> ResultSet.mapRows(map: ResultSet.() -> T) =\n    buildList { while (next()) add(map()) }\n\nprivate fun ResultSet.toPet() = Pet(\n    getLong(1),\n    getString(2),\n    getObject(3, LocalDate::class.java),\n    getLong(4),\n    Owner(\n        getLong(5),\n        getString(6),\n        getString(7),\n        getString(8),\n        getString(9),\n        City(getLong(10), getString(11)),\n    ),\n)"
      ],
      "selectedColumns": [
        "fun selectedColumns(cityId: Long) = dataSource.connection.use { connection ->\n    connection.prepareStatement(\n        \"\"\"\n        SELECT p.name, o.last_name, c.name\n        FROM pet p\n        JOIN owner o ON p.owner_id = o.id\n        JOIN city c ON o.city_id = c.id\n        WHERE o.city_id = ?\n        \"\"\".trimIndent(),\n    ).use { statement ->\n        statement.setLong(1, cityId)\n        statement.executeQuery().use { it.mapRows { PetRow(getString(1), getString(2), getString(3)) } }\n    }\n}",
        "private inline fun <T> ResultSet.mapRows(map: ResultSet.() -> T) =\n    buildList { while (next()) add(map()) }"
      ],
      "dynamic": [
        "fun dynamic(filter: Params.DynamicFilter): List<PetRow> {\n    val sql = buildString {\n        append(\n            \"\"\"\n            SELECT p.name, o.last_name, c.name\n            FROM pet p\n            JOIN owner o ON p.owner_id = o.id\n            JOIN city c ON o.city_id = c.id\n            WHERE o.city_id = ?\n            \"\"\".trimIndent(),\n        )\n        if (filter.byDate) append(\" AND p.birth_date >= ?\")\n        if (filter.byType) append(\" AND p.type_id = ?\")\n    }\n    dataSource.connection.use { connection ->\n        connection.prepareStatement(sql).use { statement ->\n            var index = 1\n            statement.setLong(index++, filter.cityId)\n            if (filter.byDate) statement.setObject(index++, filter.minBirthDate)\n            if (filter.byType) statement.setLong(index, filter.typeId)\n            statement.executeQuery().use { return it.mapRows { PetRow(getString(1), getString(2), getString(3)) } }\n        }\n    }\n}",
        "private inline fun <T> ResultSet.mapRows(map: ResultSet.() -> T) =\n    buildList { while (next()) add(map()) }"
      ],
      "keyset": [
        "fun keyset(cursor: Long) = dataSource.connection.use { connection ->\n    connection.prepareStatement(\n        \"\"\"\n        SELECT p.id, p.name, p.birth_date, p.type_id,\n               o.id, o.first_name, o.last_name, o.address, o.telephone,\n               c.id, c.name\n        FROM pet p\n        JOIN owner o ON p.owner_id = o.id\n        JOIN city c ON o.city_id = c.id\n        WHERE p.id > ?\n        ORDER BY p.id\n        LIMIT ${Dataset.PAGE_SIZE}\n        \"\"\".trimIndent(),\n    ).use { statement ->\n        statement.setLong(1, cursor)\n        statement.executeQuery().use { it.mapRows { toPet() } }\n    }\n}",
        "private inline fun <T> ResultSet.mapRows(map: ResultSet.() -> T) =\n    buildList { while (next()) add(map()) }\n\nprivate fun ResultSet.toPet() = Pet(\n    getLong(1),\n    getString(2),\n    getObject(3, LocalDate::class.java),\n    getLong(4),\n    Owner(\n        getLong(5),\n        getString(6),\n        getString(7),\n        getString(8),\n        getString(9),\n        City(getLong(10), getString(11)),\n    ),\n)"
      ],
      "objectGraph": [
        "fun objectGraph(cityId: Long) = dataSource.connection.use { connection ->\n    val owners = LinkedHashMap<Long, OwnerWithPets>()\n    connection.prepareStatement(\n        \"\"\"\n        SELECT o.id, o.first_name, o.last_name, o.address, o.telephone,\n               c.id, c.name\n        FROM owner o\n        JOIN city c ON o.city_id = c.id\n        WHERE o.city_id = ?\n        ORDER BY o.id\n        \"\"\".trimIndent(),\n    ).use { statement ->\n        statement.setLong(1, cityId)\n        statement.executeQuery().use { resultSet ->\n            while (resultSet.next()) {\n                val owner = Owner(\n                    resultSet.getLong(1),\n                    resultSet.getString(2),\n                    resultSet.getString(3),\n                    resultSet.getString(4),\n                    resultSet.getString(5),\n                    City(resultSet.getLong(6), resultSet.getString(7)),\n                )\n                owners[owner.id] = OwnerWithPets(owner, mutableListOf())\n            }\n        }\n    }\n    connection.prepareStatement(\n        \"\"\"\n        SELECT id, name, birth_date, type_id, owner_id\n        FROM pet\n        WHERE owner_id = ANY (?)\n        ORDER BY id\n        \"\"\".trimIndent(),\n    ).use { statement ->\n        statement.setArray(1, connection.createArrayOf(\"bigint\", owners.keys.toTypedArray()))\n        statement.executeQuery().use { resultSet ->\n            while (resultSet.next()) {\n                val graph = owners.getValue(resultSet.getLong(5))\n                graph.pets.add(Pet(\n                    resultSet.getLong(1),\n                    resultSet.getString(2),\n                    resultSet.getObject(3, LocalDate::class.java),\n                    resultSet.getLong(4),\n                    graph.owner,\n                ))\n            }\n        }\n    }\n    owners.values.toList()\n}"
      ],
      "updateById": [
        "fun updateById(id: Long) = inTransaction { connection ->\n    val owner = connection.prepareStatement(\n        \"SELECT id, first_name, last_name, address, telephone FROM owner WHERE id = ?\",\n    ).use { statement ->\n        statement.setLong(1, id)\n        statement.executeQuery().use { resultSet ->\n            check(resultSet.next()) { \"owner $id not found\" }\n            Owner(\n                resultSet.getLong(1),\n                resultSet.getString(2),\n                resultSet.getString(3),\n                resultSet.getString(4),\n                Params.toggleTelephone(resultSet.getString(5)),\n                null,\n            )\n        }\n    }\n    connection.prepareStatement(\"UPDATE owner SET telephone = ? WHERE id = ?\").use { statement ->\n        statement.setString(1, owner.telephone)\n        statement.setLong(2, id)\n        statement.executeUpdate()\n    }\n    owner\n}",
        "private fun <T> inTransaction(block: (Connection) -> T) =\n    dataSource.connection.use { connection ->\n        connection.autoCommit = false\n        try {\n            block(connection).also { connection.commit() }\n        } catch (e: Exception) {\n            connection.rollback()\n            throw e\n        } finally {\n            connection.autoCommit = true\n        }\n    }"
      ],
      "batchInsert": [
        "fun batchInsert(batchBase: Int) = inTransaction { connection ->\n    connection.insertReturningKeys(\"visit\", \"pet_id, visit_date, description\", 3, Dataset.BATCH_SIZE) { base, index ->\n        setLong(base + 1, Params.petIdForBatch(batchBase, index))\n        setObject(base + 2, Dataset.visitDate(batchBase + index))\n        setString(base + 3, Dataset.visitDescription(batchBase + index))\n    }\n}",
        "private fun <T> inTransaction(block: (Connection) -> T) =\n    dataSource.connection.use { connection ->\n        connection.autoCommit = false\n        try {\n            block(connection).also { connection.commit() }\n        } catch (e: Exception) {\n            connection.rollback()\n            throw e\n        } finally {\n            connection.autoCommit = true\n        }\n    }\n\nprivate fun Connection.insertReturningKeys(\n    table: String, columns: String, columnCount: Int, rowCount: Int,\n    bind: PreparedStatement.(base: Int, index: Int) -> Unit,\n): List<Long> {\n    val tuple = List(columnCount) { \"?\" }.joinToString(prefix = \"(\", postfix = \")\")\n    val tuples = List(rowCount) { tuple }.joinToString()\n    return prepareStatement(\"INSERT INTO $table ($columns) VALUES $tuples RETURNING id\").use { statement ->\n        repeat(rowCount) { index -> statement.bind(index * columnCount, index) }\n        statement.executeQuery().use { keys -> keys.mapRows { getLong(1) } }\n    }\n}\n\nprivate inline fun <T> ResultSet.mapRows(map: ResultSet.() -> T) =\n    buildList { while (next()) add(map()) }"
      ],
      "multiStatement": [
        "fun multiStatement(petId: Long) = inTransaction { connection ->\n    val description = Dataset.visitDescription(petId)\n    val id = connection.prepareStatement(\n        \"INSERT INTO visit (pet_id, visit_date, description) VALUES (?, ?, ?)\",\n        Statement.RETURN_GENERATED_KEYS,\n    ).use { insert ->\n        insert.setLong(1, petId)\n        insert.setObject(2, Dataset.visitDate(petId))\n        insert.setString(3, description)\n        insert.executeUpdate()\n        insert.generatedKeys.use { keys ->\n            keys.next()\n            keys.getLong(1)\n        }\n    }\n    connection.prepareStatement(\"UPDATE visit SET description = ? WHERE id = ?\").use { update ->\n        update.setString(1, \"$description (rechecked)\")\n        update.setLong(2, id)\n        update.executeUpdate()\n    }\n    id\n}",
        "private fun <T> inTransaction(block: (Connection) -> T) =\n    dataSource.connection.use { connection ->\n        connection.autoCommit = false\n        try {\n            block(connection).also { connection.commit() }\n        } catch (e: Exception) {\n            connection.rollback()\n            throw e\n        } finally {\n            connection.autoCommit = true\n        }\n    }"
      ],
      "graphInsert": [
        "fun graphInsert(graphs: List<Params.GraphInsert>) = inTransaction { connection ->\n    val ownerIds = connection.insertReturningKeys(\n        \"owner\", \"first_name, last_name, address, telephone, city_id\", 5, graphs.size,\n    ) { base, index ->\n        val graph = graphs[index]\n        setString(base + 1, Dataset.firstName(graph.seed))\n        setString(base + 2, Dataset.lastName(graph.seed))\n        setString(base + 3, Dataset.address(graph.seed))\n        setString(base + 4, Dataset.telephone(graph.seed))\n        setLong(base + 5, graph.cityId)\n    }\n    val petIds = connection.insertReturningKeys(\n        \"pet\", \"name, birth_date, type_id, owner_id\", 4, graphs.size,\n    ) { base, index ->\n        val graph = graphs[index]\n        setString(base + 1, Dataset.petName(graph.seed))\n        setObject(base + 2, Dataset.petBirthDate(graph.seed))\n        setLong(base + 3, graph.typeId)\n        setLong(base + 4, ownerIds[index])\n    }\n    connection.insertReturningKeys(\n        \"visit\", \"pet_id, visit_date, description\", 3, graphs.size,\n    ) { base, index ->\n        val graph = graphs[index]\n        setLong(base + 1, petIds[index])\n        setObject(base + 2, Dataset.visitDate(graph.seed))\n        setString(base + 3, Dataset.visitDescription(graph.seed))\n    }\n}",
        "private fun <T> inTransaction(block: (Connection) -> T) =\n    dataSource.connection.use { connection ->\n        connection.autoCommit = false\n        try {\n            block(connection).also { connection.commit() }\n        } catch (e: Exception) {\n            connection.rollback()\n            throw e\n        } finally {\n            connection.autoCommit = true\n        }\n    }\n\nprivate fun Connection.insertReturningKeys(\n    table: String, columns: String, columnCount: Int, rowCount: Int,\n    bind: PreparedStatement.(base: Int, index: Int) -> Unit,\n): List<Long> {\n    val tuple = List(columnCount) { \"?\" }.joinToString(prefix = \"(\", postfix = \")\")\n    val tuples = List(rowCount) { tuple }.joinToString()\n    return prepareStatement(\"INSERT INTO $table ($columns) VALUES $tuples RETURNING id\").use { statement ->\n        repeat(rowCount) { index -> statement.bind(index * columnCount, index) }\n        statement.executeQuery().use { keys -> keys.mapRows { getLong(1) } }\n    }\n}\n\nprivate inline fun <T> ResultSet.mapRows(map: ResultSet.() -> T) =\n    buildList { while (next()) add(map()) }"
      ]
    },
    "total": 259
  },
  "stormJava": {
    "file": "StormQueries.java",
    "language": "java",
    "href": "https://github.com/storm-orm/storm-framework/blob/main/storm-java/src/test/java/st/orm/tutorial/comparison/StormQueries.java",
    "sources": {
      "singleRowById": [
        "Visit singleRowById(long id) {\n    return visits.getById(id);\n}"
      ],
      "joinWithMapping": [
        "List<Pet> joinWithMapping(long base, int rows) {\n    return pets.findAll(where(Pet_.id, GREATER_THAN, base).and(where(Pet_.id, LESS_THAN_OR_EQUAL, base + rows)));\n}"
      ],
      "selectedColumns": [
        "List<PetRow> selectedColumns(long cityId) {\n    return pets.select(PetRow.class, sql(\"${Pet_.name}, ${Pet_.owner.lastName}, ${Pet_.owner.city.name}\"))\n            .where(Pet_.owner.city.id, EQUALS, cityId)\n            .getResultList();\n}"
      ],
      "dynamic": [
        "List<PetRow> dynamic(Params.DynamicFilter filter) {\n    var query = pets.select(PetRow.class, sql(\"${Pet_.name}, ${Pet_.owner.lastName}, ${Pet_.owner.city.name}\"))\n            .where(Pet_.owner.city.id, EQUALS, filter.cityId());\n    if (filter.byDate()) {\n        query = query.where(Pet_.birthDate, GREATER_THAN_OR_EQUAL, filter.minBirthDate());\n    }\n    if (filter.byType()) {\n        query = query.where(Pet_.type.id, EQUALS, filter.typeId());\n    }\n    return query.getResultList();\n}"
      ],
      "keyset": [
        "List<Pet> keyset(long cursor) {\n    return pets.scroll(Scrollable.of(Pet_.id, Dataset.PAGE_SIZE).after(cursor)).content();\n}"
      ],
      "objectGraph": [
        "List<OwnerWithPets> objectGraph(long cityId) {\n    return ownersWithPets.select()\n            .where(OwnerWithPets_.city.id, EQUALS, cityId)\n            .orderBy(OwnerWithPets_.id)\n            .getResultList();\n}"
      ],
      "updateById": [
        "OwnerCityRef updateById(long id) {\n    return transaction(tx -> {\n        var owner = owners.getById(id);\n        var updated = OwnerCityRef_.builder(owner)\n                .telephone(Params.toggleTelephone(owner.telephone()))\n                .build();\n        owners.update(updated);\n        return updated;\n    });\n}\n\n@DbTable(\"owner\")\n@DynamicUpdate(UpdateMode.FIELD)\nrecord OwnerCityRef(\n    @PK Long id,\n    String firstName,\n    String lastName,\n    String address,\n    String telephone,\n    @FK Ref<City> city\n) implements Entity<Long> {}"
      ],
      "batchInsert": [
        "List<Long> batchInsert(int base) {\n    var newVisits = IntStream.range(0, Dataset.BATCH_SIZE)\n            .mapToObj(i -> Visit_.builder()\n                    .pet(Params.petIdForBatch(base, i))\n                    .visitDate(Dataset.visitDate(base + i))\n                    .description(Dataset.visitDescription(base + i))\n                    .build())\n            .toList();\n    return transaction(tx -> visits.insertAndFetchIds(newVisits));\n}"
      ],
      "multiStatement": [
        "Long multiStatement(long petId) {\n    return transaction(tx -> {\n        var visit = Visit_.builder()\n                .pet(petId)\n                .visitDate(Dataset.visitDate(petId))\n                .description(Dataset.visitDescription(petId))\n                .build();\n        var id = visits.insertAndFetchId(visit);\n        visits.update(Visit_.builder(visit).id(id).description(visit.description() + \" (rechecked)\").build());\n        return id;\n    });\n}"
      ],
      "graphInsert": [
        "List<Long> graphInsert(List<Params.GraphInsert> graphs) {\n    return transaction(tx -> {\n        var visits = graphs.stream().map(graph -> {\n            int seed = graph.seed();\n            var owner = Owner_.builder()\n                    .firstName(Dataset.firstName(seed))\n                    .lastName(Dataset.lastName(seed))\n                    .address(Dataset.address(seed))\n                    .telephone(Dataset.telephone(seed))\n                    .city(new City(graph.cityId(), \"\"))\n                    .build();\n            var pet = Pet_.builder()\n                    .name(Dataset.petName(seed))\n                    .birthDate(Dataset.petBirthDate(seed))\n                    .type(graph.typeId())\n                    .owner(owner)\n                    .build();\n            return Visit_.builder()\n                    .pet(pet)\n                    .visitDate(Dataset.visitDate(seed))\n                    .description(Dataset.visitDescription(seed))\n                    .build();\n        }).toList();\n        return orm.writeSet().insertAndFetchIds(visits);\n    });\n}"
      ]
    },
    "total": 99
  }
};

// The numbered lines: blank lines and comments do not count.
export const countLines = (source) =>
  source.split('\n').filter((line) => line.trim() && !line.trim().startsWith('//')).length;
